// Login steps and frame layout follow tsunglung/esphome-cuktech-ble (MIT License).
package app.chargehub.miot

import app.chargehub.bytes
import app.chargehub.le32
import app.chargehub.u16le
import app.chargehub.u8
import kotlinx.coroutines.delay
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom

/** The four characteristics of the Xiaomi `fe95` service that a session uses. */
object MiChar {
    const val CONTROL = 0x10
    const val AUTH = 0x19
    const val SEND = 0x1A
    const val RECEIVE = 0x1B
}

interface MiLink {
    suspend fun write(char: Int, data: ByteArray)

    /** Returns the next notification of [char], or null after [timeoutMs]. Throws when the link drops. */
    suspend fun receive(char: Int, timeoutMs: Long): ByteArray?

    /** Discards the queued notifications of [char]. */
    fun drain(char: Int)
}

/** A decrypted property message. [op] 3 answers a read; [op] 4 reports a change. */
class MiMessage(val op: Int, val siid: Int, val piid: Int, val value: ByteArray) {
    companion object {
        const val READ_REPLY = 3
        const val CHANGED = 4

        fun parse(plain: ByteArray): MiMessage? {
            if (plain.size < 9) return null
            val op = plain.u8(4)
            // A read reply carries a two-byte result code before the value header.
            val start = minOf(if (op == READ_REPLY) 13 else 11, plain.size)
            return MiMessage(op, plain.u8(6), plain.u16le(7), plain.copyOfRange(start, plain.size))
        }
    }
}

private val READY = bytes(0, 0, 1, 1)
private val DONE = bytes(0, 0, 1, 0)
private val ACK = bytes(0, 0, 3, 0)

/** The device has another token. Xiaomi Home makes a new one each time it pairs the device. */
class WrongToken : IOException("The token does not match this device")

/**
 * A Xiaomi BLE session: the standard login with the 12-byte device token, then encrypted
 * property messages.
 */
class MiSession(private val link: MiLink, private val token: ByteArray, private val log: (String) -> Unit) {
    private var deviceKey = ByteArray(0)
    private var appKey = ByteArray(0)
    private var deviceIv = ByteArray(0)
    private var appIv = ByteArray(0)
    private var sendCounter = 0
    private var sequence = 1

    suspend fun login() {
        // The device first offers a key exchange that the token login does not use. It still
        // expects an echo and a filler reply before it accepts the login command.
        link.drain(MiChar.AUTH)
        link.write(MiChar.CONTROL, bytes(0xA4))
        val hello = authFrame(3000) ?: throw IOException("The device does not answer the sign-in")
        hello[2]++
        link.write(MiChar.AUTH, hello)
        val exchange = keyOffer() ?: throw IOException("The device sent no key exchange data")
        link.write(MiChar.AUTH, bytes(0, 0, 5, 1) + ByteArray(exchange.size - 4) { 0xF2.toByte() })
        delay(600)
        link.drain(MiChar.AUTH)

        delay(50)
        link.write(MiChar.CONTROL, bytes(0x24, 0, 0, 0))
        val appRandom = ByteArray(16).also { SecureRandom().nextBytes(it) }
        sendParcel(0x0B, appRandom)
        val deviceRandom = receiveParcel(3000)?.takeIf { it.size >= 16 }?.copyOf(16)
            ?: throw IOException("The device sent no random value")
        val deviceProof = receiveParcel(3000)?.takeIf { it.size >= 32 }?.copyOf(32)
            ?: throw IOException("The device sent no signature")

        val derived = hkdfSha256(token, appRandom + deviceRandom, "mible-login-info".toByteArray(), 40)
        deviceKey = derived.copyOfRange(0, 16)
        appKey = derived.copyOfRange(16, 32)
        deviceIv = derived.copyOfRange(32, 36)
        appIv = derived.copyOfRange(36, 40)
        if (!MessageDigest.isEqual(hmacSha256(deviceKey, deviceRandom + appRandom), deviceProof)) {
            throw WrongToken()
        }
        sendParcel(0x0A, hmacSha256(appKey, appRandom + deviceRandom), needDone = false)

        val deadline = System.currentTimeMillis() + 8000
        while (true) {
            val left = deadline - System.currentTimeMillis()
            val result = (if (left > 0) link.receive(MiChar.CONTROL, left) else null)
                ?: throw IOException("The device did not confirm the login")
            when (result.firstOrNull()?.toInt()?.and(0xFF)) {
                0x21, 0x11 -> break
                0x23, 0x12 -> throw IOException("The device refused the login")
                else -> Unit
            }
        }
        sendCounter = 0
        sequence = 1
    }

    /** Asks for one property. The answer arrives through [receive]. */
    suspend fun read(siid: Int, piid: Int) {
        send(bytes(12, 0x20, sequence, 0, 0x02, 0x01, siid, piid, piid shr 8, 0x01, 0x10, 0))
        sequence = (sequence + 1) and 0xFF
    }

    /** Keeps the device from closing an idle link. */
    suspend fun keepAlive() = link.write(MiChar.RECEIVE, bytes(0, 0, 0, 0))

    /** Returns the next decrypted message, or null after [timeoutMs]. */
    suspend fun receive(timeoutMs: Long): ByteArray? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) return null
            val frame = link.receive(MiChar.RECEIVE, left) ?: return null
            if (frame.size < 4) continue
            val sealed = when (frame.u8(2)) {
                0 -> if (frame.size >= 6) collect(MiChar.RECEIVE, frame.u16le(4)) else continue
                2 -> frame.copyOfRange(4, frame.size).also { link.write(MiChar.RECEIVE, ACK) }
                else -> continue
            }
            open(sealed)?.let { return it }
            log("Cannot decrypt a message from the device")
        }
    }

    private suspend fun send(plain: ByteArray) {
        val counter = sendCounter++
        val sealed = ccmSeal(appKey, appIv + ByteArray(4) + le32(counter), plain, 4)
        link.write(MiChar.SEND, bytes(0, 0, 0, 0, 1, 0))
        expect(MiChar.SEND, READY, 3000) ?: throw IOException("The device is not ready for a command")
        link.write(MiChar.SEND, bytes(1, 0, counter, counter shr 8) + sealed)
        expect(MiChar.SEND, DONE, 3000) ?: throw IOException("The device did not take the command")
    }

    private fun open(sealed: ByteArray): ByteArray? {
        if (sealed.size < 6) return null
        val nonce = deviceIv + ByteArray(4) + bytes(sealed.u8(0), sealed.u8(1), 0, 0)
        return ccmOpen(deviceKey, nonce, sealed.copyOfRange(2, sealed.size), 4)
    }

    /** Sends [data] as one numbered frame after the device reports that it is ready. */
    private suspend fun sendParcel(command: Int, data: ByteArray, needDone: Boolean = true) {
        link.write(MiChar.AUTH, bytes(0, 0, 0, command, 1, 0))
        expect(MiChar.AUTH, READY, 15_000) ?: throw IOException("The device is not ready for the login data")
        link.write(MiChar.AUTH, bytes(1, 0) + data)
        val done = expect(MiChar.AUTH, DONE, 3000)
        if (done == null && needDone) throw IOException("The device did not take the login data")
    }

    private suspend fun receiveParcel(timeoutMs: Long): ByteArray? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) return null
            val frame = link.receive(MiChar.AUTH, left) ?: return null
            if (frame.size < 4) continue
            when (frame.u8(2)) {
                2, 4 -> {
                    link.write(MiChar.AUTH, ACK)
                    return frame.copyOfRange(4, frame.size)
                }
                0 -> if (frame.size >= 6) return collect(MiChar.AUTH, frame.u16le(4))
            }
        }
    }

    /** Reads [count] numbered frames that the device announced, and joins their data. */
    private suspend fun collect(char: Int, count: Int): ByteArray {
        link.write(char, READY)
        var data = ByteArray(0)
        repeat(minOf(count, 100)) {
            val part = link.receive(char, 3000) ?: return@repeat
            if (part.size > 2) data += part.copyOfRange(2, part.size)
        }
        link.write(char, DONE)
        return data
    }

    private suspend fun authFrame(timeoutMs: Long): ByteArray? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) return null
            val frame = link.receive(MiChar.AUTH, left) ?: return null
            if (frame.size >= 4 && (frame.u8(2) == 2 || frame.u8(2) == 4)) return frame
        }
    }

    private suspend fun keyOffer(): ByteArray? {
        val deadline = System.currentTimeMillis() + 8000
        while (true) {
            val frame = authFrame(deadline - System.currentTimeMillis()) ?: return null
            if (frame.u8(2) == 4 && frame.size >= 20) return frame
        }
    }

    private suspend fun expect(char: Int, wanted: ByteArray, timeoutMs: Long): ByteArray? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) return null
            val frame = link.receive(char, left) ?: return null
            if (frame.contentEquals(wanted)) return frame
        }
    }
}
