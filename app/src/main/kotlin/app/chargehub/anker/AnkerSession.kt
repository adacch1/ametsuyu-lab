// Negotiation order and message numbers follow flip-dots/SolixBLE (MIT License).
package app.chargehub.anker

import app.chargehub.DeviceSession
import app.chargehub.bytes
import app.chargehub.hex
import app.chargehub.le16
import app.chargehub.le32
import app.chargehub.u16le
import app.chargehub.u8
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.TimeZone

/** The command and telemetry characteristics of one connected Anker device. */
interface AnkerLink {
    suspend fun write(packet: ByteArray)

    /** Suspends until the next notification. Throws when the link drops. */
    suspend fun receive(): ByteArray
}

private const val CONNECT = 0x001
private const val NEGOTIATE_CAPABILITY = 0x003
private const val SET_CAPABILITY = 0x005
private const val GET_PUBLIC_KEY = 0x021
private const val GET_AES_KEY = 0x022
private const val GET_AUTHENTICATION = 0x027
private const val GET_DEVICE_INFO = 0x029
private const val STATUS = 0x200
private const val FAULT = 0x301
private const val RESPONSE = 0x800
private val TELEMETRY = setOf(0x300, 0x402, 0x405)
private const val REPLY_TIMEOUT_MS = 10_000L
private const val ACK_TIMEOUT_MS = 2_500L
private const val BUTTON_TIMEOUT_MS = 60_000L

/** The device writes the last chunks to its flash memory before it answers. */
private const val STORE_TIMEOUT_MS = 10_000L
private const val REFRESH_MS = 15_000L

/** One damaged frame can happen. This many in a row mean that the keys are wrong. */
private const val MAX_UNREADABLE = 5

/** Identity that the device sends before the sign-in. */
class AnkerInfo(val name: String?, val firmware: String?, val serial: String?)

/**
 * Runs the encrypted negotiation with ECDH keys that Anker Prime devices use, then reads
 * telemetry and sends commands.
 *
 * @param clientToken identifies this phone to the device. The device accepts any 40-character
 *   value, and asks for a button press the first time it sees a value.
 */
class AnkerSession(
    private val link: AnkerLink,
    private val clientToken: String,
    private val region: String,
    remembered: Map<String, Int> = emptyMap(),
    private val log: (String) -> Unit,
) : DeviceSession {
    val state = MutableStateFlow(AnkerState(written = remembered))
    val info = MutableStateFlow<AnkerInfo?>(null)
    val fault = MutableStateFlow<String?>(null)

    /** What the owner has to do before the device accepts this phone, or null. */
    val hint = MutableStateFlow<String?>(null)

    /** Null until the first telemetry message shows which model this is. */
    @Volatile
    var device: AnkerDevice? = null
        private set

    private class Ack(val status: Int, val params: Map<Int, ByteArray>)

    // The receive loop and the callers of set run on different threads.
    @Volatile
    private var keys: Keys? = null

    @Volatile
    private var authorized = false
    private var mtu: Int? = null
    private var authMethod: Int? = null
    private var ecdh: Ecdh? = null
    private val fragments = HashMap<Int, MutableList<ByteArray>>()

    /** One command waits for its answer at a time. */
    private val commands = Mutex()

    @Volatile
    private var pending: Pair<Int, CompletableDeferred<Ack>>? = null

    /** Returns only by throwing: when the link drops or the device refuses the negotiation. */
    suspend fun run(onAuthorized: () -> Unit, onTelemetry: (Map<Int, ByteArray>) -> Unit): Nothing = coroutineScope {
        launch {
            while (true) {
                delay(REFRESH_MS)
                // A picture transfer holds the lock for longer. Skip the refresh, because it would break the transfer.
                if (authorized && commands.tryLock()) {
                    try {
                        command(STATUS, 0xA1 to bytes(0x21))
                    } finally {
                        commands.unlock()
                    }
                }
            }
        }
        receiveAll(onAuthorized, onTelemetry)
    }

    private suspend fun receiveAll(onAuthorized: () -> Unit, onTelemetry: (Map<Int, ByteArray>) -> Unit): Nothing {
        var replied = false
        var attempts = 0
        var unreadable = 0
        while (true) {
            if (!replied) {
                if (attempts++ == 3) throw IOException("The device does not answer the sign-in")
                negotiate(CONNECT, 0xA1 to timestamp())
            }
            val limit = when {
                authorized -> Long.MAX_VALUE
                hint.value != null -> BUTTON_TIMEOUT_MS
                else -> REPLY_TIMEOUT_MS
            }
            val raw = withTimeoutOrNull(limit) { link.receive() }
            if (raw == null) {
                if (!replied) continue
                // A new connection makes the device ask for its button again.
                throw IOException(if (hint.value != null) "Nobody pressed the button on the device" else "The device does not answer the sign-in")
            }
            if (handle(raw, onAuthorized, onTelemetry)) {
                replied = true
                unreadable = 0
            } else if (++unreadable == MAX_UNREADABLE) {
                // Android can reuse the link of an earlier session. The device then keeps the old keys until the link drops.
                throw IOException("The device still uses its last session")
            }
        }
    }

    /** Sets one control. Returns after the device confirms the change, and throws when it does not. */
    override suspend fun set(id: String, value: Int) = commands.withLock {
        val device = model()
        for (command in device.commands(id, value, state.value)) {
            confirm(request(command))
        }
        state.update { AnkerState(it.live, it.settings, device.written(id, value, it)) }
        command(STATUS, 0xA1 to bytes(0x21))
    }

    /** Sets the power limits of all ports. The device then uses its custom mode. */
    override suspend fun setLimits(watts: List<Int>) = commands.withLock {
        val device = model()
        val ways = device.limitCommands(watts)
        var ack: Ack? = null
        for (way in ways) {
            ack = request(way)
            if (ack?.status == 0) break
        }
        confirm(ack)
        state.update { AnkerState(it.live, it.settings, device.writtenLimits(watts, it)) }
        command(STATUS, 0xA1 to bytes(0x21))
    }

    /** Stores a [PICTURE_SIZE] square JPEG on the device and shows it as the screensaver. */
    override suspend fun sendPicture(jpeg: ByteArray, onProgress: (Float) -> Unit) = commands.withLock {
        val device = model()
        val transfer = PictureTransfer(device, jpeg)
        val selected = send(transfer.select)
        if (device == Charger160 && selected?.status == 0) return@withLock onProgress(1f)
        if (selected == null || (selected.status != 0 && selected.status != PICTURE_MISSING)) confirm(selected)
        confirm(send(transfer.start))
        var index = 0
        while (index < transfer.chunks) {
            val last = (index until transfer.chunks).first(transfer::isAcknowledged)
            val final = last == transfer.chunks - 1
            val ack = expect(0x221, if (final) STORE_TIMEOUT_MS else ACK_TIMEOUT_MS) {
                for (i in index..last) write(transfer.chunk(i), timed = transfer.timedChunks)
            }
            if (!(final && ack?.status == PICTURE_STORED)) confirm(ack)
            index = last + 1
            onProgress(index.toFloat() / transfer.chunks)
        }
        // The bank stores the picture first and shows it after a second select.
        if (device == Bank26k) confirm(send(transfer.select))
        command(STATUS, 0xA1 to bytes(0x21))
    }

    private fun model() = device ?: throw IOException("The device has not reported its model yet")

    private fun confirm(ack: Ack?) {
        if (ack == null) throw IOException("The device did not confirm the change")
        if (ack.status != 0) throw IOException("The device refused the change (status ${ack.status})")
    }

    /** Sends [command]. Tries the other form of the time stamp when the device refuses or ignores the first one. */
    private suspend fun request(command: AnkerCommand): Ack? {
        val first = send(command)
        if (first?.status == 0) return first
        return send(AnkerCommand(command.message, *command.params, typedTime = !command.typedTime)) ?: first
    }

    private suspend fun send(command: AnkerCommand): Ack? = expect(command.message, ACK_TIMEOUT_MS) { write(command) }

    /** Runs [block], and returns the next answer to [message] or null after [timeoutMs]. */
    private suspend fun expect(message: Int, timeoutMs: Long, block: suspend () -> Unit): Ack? {
        val answer = CompletableDeferred<Ack>()
        pending = message to answer
        try {
            block()
            return withTimeoutOrNull(timeoutMs) { answer.await() }
        } finally {
            pending = null
        }
    }

    private suspend fun write(command: AnkerCommand, timed: Boolean = true) {
        val time = if (command.typedTime) typed(3, timestamp()) else timestamp()
        val params = if (timed) command.params.toList() + (0xFE to time) else command.params.toList()
        send(Channel.SESSION, command.message, Tlv.build(*params.toTypedArray()))
    }

    /** Returns false for a frame that this session cannot read. */
    private suspend fun handle(raw: ByteArray, onAuthorized: () -> Unit, onTelemetry: (Map<Int, ByteArray>) -> Unit): Boolean {
        val packet = Packet.decode(raw)
        if (packet == null) {
            log("Dropped a malformed frame: ${raw.hex()}")
            return false
        }
        var payload = if (packet.fragmented) reassemble(packet) ?: return true else packet.payload
        // Some models answer the clock and the registration on the session channel.
        val lateNegotiation = packet.channel != Channel.NEGOTIATION && packet.response && !authorized &&
            (packet.message == GET_AES_KEY || packet.message == GET_AUTHENTICATION)
        payload = try {
            gcmOpen(keys ?: Keys.STATIC, payload)
        } catch (e: java.security.GeneralSecurityException) {
            // Charger firmware 0.0.5.2 leaves the flag out of some encrypted reports and sends others in plain text.
            if (packet.encrypted) {
                log("Cannot decrypt message %03x".format(packet.msgtype))
                return false
            }
            payload
        }
        when {
            packet.channel == Channel.NEGOTIATION || lateNegotiation -> {
                if (!packet.response) return true
                onNegotiation(packet.message, Tlv.parse(payload))
                if (authorized && packet.message == GET_AUTHENTICATION) authorize(onAuthorized)
            }
            packet.channel != Channel.SESSION && packet.channel != Channel.APP -> Unit
            packet.msgtype in TELEMETRY -> {
                // A push that decrypts proves that the device accepted this client.
                if (!authorized && packet.encrypted) {
                    authorized = true
                    authorize(onAuthorized)
                }
                val params = Tlv.parse(payload).params
                if (device == null) {
                    device = ankerDevice(params)
                    if (device != null) log("Model ${device!!.model.number}")
                }
                state.update { AnkerState(params, it.settings, it.written) }
                onTelemetry(params)
            }
            packet.msgtype == STATUS or RESPONSE -> onStatus(Tlv.parse(payload).params)
            packet.response -> {
                val reply = Tlv.parse(payload)
                pending?.takeIf { it.first == packet.message }?.second?.complete(Ack(reply.status ?: 0, reply.params))
                if (reply.status != null && reply.status != 0) log("Answer %03x: %s".format(packet.message, payload.hex()))
            }
            else -> onEvent(packet.message, Tlv.parse(payload).params, payload)
        }
        return true
    }

    private fun onStatus(params: Map<Int, ByteArray>) {
        if (state.value.settings.isEmpty()) log("Settings " + params.entries.joinToString(" ") { "%02x=%s".format(it.key, it.value.hex()) })
        state.update { AnkerState(it.live, params, device?.keepWritten(it.written, params) ?: it.written) }
        // The charger can answer with its port readings before it starts the telemetry.
        if (device == null) device = ankerDevice(params)
    }

    private fun onEvent(message: Int, params: Map<Int, ByteArray>, payload: ByteArray) {
        val device = device ?: return
        val change = device.event(message, params)
        if (change != null) state.update { AnkerState(it.live, it.settings, it.written + change) }
        if (message == FAULT) fault.value = device.fault(message, params)
        if (change == null && message != FAULT) log("Message %03x: %s".format(message, payload.hex()))
    }

    private suspend fun onNegotiation(message: Int, reply: Tlv) {
        val status = reply.status ?: 0xFF
        when (message) {
            CONNECT -> negotiate(
                NEGOTIATE_CAPABILITY, 0xA1 to timestamp(), 0xA3 to bytes(0x20), 0xA4 to le16(0xF000),
            )
            NEGOTIATE_CAPABILITY -> {
                mtu = reply[0xA2]?.takeIf { it.size >= 2 }?.u16le(0)
                authMethod = reply[0xA5]?.firstOrNull()?.toInt()?.and(0xFF)
                val method = reply[0xA3]?.firstOrNull()?.toInt()?.and(0xFF) ?: 0
                if (method and 0x44 == 0 || authMethod == null) {
                    throw IOException("The device offers no ECDH key exchange (method 0x%02x)".format(method))
                }
                negotiate(GET_DEVICE_INFO, 0xA1 to timestamp())
            }
            GET_DEVICE_INFO -> {
                fun text(tag: Int) = reply[tag]?.toString(Charsets.US_ASCII)?.trim { it <= ' ' }?.ifEmpty { null }
                info.value = AnkerInfo(text(0xA2), text(0xA3), text(0xA4))
                log("Firmware ${text(0xA3)}")
                negotiate(
                    SET_CAPABILITY,
                    0xA1 to timestamp(),
                    0xA3 to bytes(0x20),
                    0xA4 to le16(mtu ?: 0xF000),
                    0xA5 to bytes(0x44),
                    0xA6 to bytes(authMethod!!),
                )
            }
            SET_CAPABILITY -> {
                if (status != 0) throw IOException("The device refused the key exchange (status $status)")
                ecdh = Ecdh().also { negotiate(GET_PUBLIC_KEY, 0xA1 to it.publicBytes) }
            }
            GET_PUBLIC_KEY -> {
                val deviceKey = reply[0xA1] ?: throw IOException("The device sent no public key")
                keys = Keys.fromSecret(ecdh!!.secret(deviceKey))
                negotiate(
                    GET_AES_KEY,
                    0xA1 to timestamp(),
                    0xA3 to le32(-TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000),
                    0xA5 to posixTimeZone().toByteArray(),
                )
            }
            GET_AES_KEY -> if (!authorized) {
                negotiate(GET_AUTHENTICATION, 0xA1 to timestamp(), 0xA2 to clientToken.toByteArray())
            }
            GET_AUTHENTICATION -> when (status) {
                0 -> authorized = true
                9 -> {
                    log("Waiting for the button on the device")
                    hint.value = "Press the button on the device to accept this phone."
                }
                else -> throw IOException("The device refused this phone (status $status)")
            }
        }
    }

    /** Sends the region and the owner. Prime chargers start their telemetry after these two. */
    private suspend fun authorize(onAuthorized: () -> Unit) {
        hint.value = null
        command(0x200, 0xA1 to bytes(0x21))
        command(
            0x20A,
            0xA1 to bytes(0x21),
            0xA2 to typed(2, region.toByteArray()),
            0xA3 to typed(4, clientToken.toByteArray()),
        )
        onAuthorized()
    }

    private suspend fun negotiate(message: Int, vararg params: Pair<Int, ByteArray>) =
        send(Channel.NEGOTIATION, message, Tlv.build(*params))

    private suspend fun command(message: Int, vararg params: Pair<Int, ByteArray>) =
        send(Channel.SESSION, message, Tlv.build(*params, 0xFE to typed(3, timestamp())))

    private suspend fun send(channel: Int, message: Int, plain: ByteArray) {
        val sealed = gcmSeal(keys ?: Keys.STATIC, plain)
        link.write(Packet(channel, message, sealed, encrypted = true).encode())
    }

    /** The first payload byte of a fragment holds its index and the total, one nibble each. */
    private fun reassemble(packet: Packet): ByteArray? {
        if (packet.payload.isEmpty()) return null
        val index = packet.payload.u8(0) shr 4
        val total = packet.payload.u8(0) and 0x0F
        val parts = fragments.getOrPut(packet.channel shl 12 or packet.msgtype) { mutableListOf() }
        parts += packet.payload.copyOfRange(1, packet.payload.size)
        if (index != parts.size) {
            parts.clear()
            return null
        }
        if (index != total) return null
        return parts.reduce { a, b -> a + b }.also { parts.clear() }
    }

    private fun timestamp() = le32((System.currentTimeMillis() / 1000).toInt())

    // ponytail: sends the present UTC offset without daylight saving rules. The charger clock
    // is off by the shift after a change until the next connection. Send the full rule if
    // that matters.
    private fun posixTimeZone(): String {
        val minutes = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
        val sign = if (minutes < 0) "-" else "+"
        val west = if (minutes < 0) "" else "-"
        val h = Math.abs(minutes) / 60
        val m = Math.abs(minutes) % 60
        return if (m == 0) "<%s%02d>%s%d".format(sign, h, west, h)
        else "<%s%02d%02d>%s%d:%02d".format(sign, h, m, west, h, m)
    }
}
