package app.chargehub

import app.chargehub.anker.AnkerLink
import app.chargehub.anker.AnkerSession
import app.chargehub.anker.Bank26k
import app.chargehub.anker.Charger160
import app.chargehub.anker.Ecdh
import app.chargehub.anker.Keys
import app.chargehub.anker.Packet
import app.chargehub.anker.PictureTransfer
import app.chargehub.anker.Tlv
import app.chargehub.anker.gcmOpen
import app.chargehub.anker.gcmSeal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.zip.CRC32

/** The device side of the protocol. [answer] returns the status and the parameters for a session command. */
private class FakeAnker(
    private val live: String,
    private val settings: String,
    private val needsButton: Boolean = false,
    private val answer: (message: Int, params: Map<Int, ByteArray>) -> ByteArray? = { _, _ -> bytes(0) },
) : AnkerLink {
    private val out = Channel<ByteArray>(Channel.UNLIMITED)
    private val ecdh = Ecdh()
    private var keys = Keys.STATIC
    val received = mutableListOf<Pair<Int, Map<Int, ByteArray>>>()

    override suspend fun receive() = out.receive()

    fun drop() = out.close(IOException("Disconnected"))

    fun pressButton() = reply(1, 0x027, bytes(0))

    fun refuse() = reply(1, 0x027, bytes(4))

    fun push(message: Int, params: ByteArray, encrypted: Boolean = true) {
        val payload = if (encrypted) gcmSeal(keys, params) else params
        out.trySend(Packet(0x0F, message, payload, encrypted = encrypted).encode())
    }

    private fun reply(channel: Int, message: Int, body: ByteArray, with: Keys = keys) {
        out.trySend(Packet(channel, message, gcmSeal(with, body), response = true, encrypted = true).encode())
    }

    override suspend fun write(packet: ByteArray) {
        val frame = Packet.decode(packet)!!
        val params = Tlv.parse(gcmOpen(keys, frame.payload)).params
        if (frame.channel == 0x01) {
            when (frame.message) {
                0x003 -> reply(1, 0x003, bytes(0) + tlv("a2=f000 a3=44 a5=01"))
                0x029 -> reply(1, 0x029, bytes(0) + Tlv.build(0xA2 to "Prime".toByteArray(), 0xA3 to "v0.0.5.2".toByteArray(), 0xA4 to "TESTSERIAL".toByteArray()))
                0x021 -> {
                    reply(1, 0x021, bytes(0) + Tlv.build(0xA1 to ecdh.publicBytes))
                    keys = Keys.fromSecret(ecdh.secret(params.getValue(0xA1)))
                }
                0x027 -> reply(1, 0x027, bytes(if (needsButton) 9 else 0))
                else -> reply(1, frame.message, bytes(0))
            }
            return
        }
        received += frame.message to params
        when (frame.message) {
            0x200 -> reply(0x0F, 0x200, bytes(0) + tlv(settings))
            0x20A -> push(0x300, tlv(live))
            else -> answer(frame.message, params)?.let { reply(0x0F, frame.message, it) }
        }
    }

    private fun tlv(text: String) = text.split(' ').fold(ByteArray(0)) { all, part ->
        all + Tlv.build(part.substringBefore('=').toInt(16) to part.substringAfter('=').unhex())
    }
}

private const val CHARGER_LIVE = "a5=0401784d2505250a a6=0401d04d7503d806 a7=0401d81302017f00"
private const val CHARGER_SETTINGS = "a8=0101 a9=0150 aa=0100"
private const val BANK_LIVE = "a2=045800 a8=0400000000000000 a9=0400000000000000 ac=0400000000000000"

class AnkerSessionTest {
    /** Signs in to [fake], runs [block], and then drops the link. */
    private fun session(fake: FakeAnker, block: suspend CoroutineScope.(AnkerSession) -> Unit) = runTest {
        val ready = Channel<Unit>(Channel.CONFLATED)
        val session = AnkerSession(fake, "t".repeat(40), "VN") {}
        val job = launch {
            val end = runCatching { session.run(onAuthorized = {}, onTelemetry = { ready.trySend(Unit) }) }
            // Any other exception means that a frame from the device broke the session.
            end.exceptionOrNull()?.takeIf { it !is IOException }?.let { throw it }
        }
        assertNotNull(withTimeoutOrNull(5_000) { ready.receive() })
        block(session)
        fake.drop()
        job.join()
    }

    private suspend fun failure(block: suspend () -> Unit) = runCatching { block() }.exceptionOrNull()?.message

    @Test
    fun signsInAndRecognizesTheModel() = session(FakeAnker(CHARGER_LIVE, CHARGER_SETTINGS)) { session ->
        assertEquals(Charger160, session.device)
        assertEquals("TESTSERIAL", session.info.value!!.serial)
        assertEquals("v0.0.5.2", session.info.value!!.firmware)
        assertEquals(3, Charger160.view(session.state.value).ports.size)
    }

    @Test
    fun asksForTheButtonAndWaits() = runTest {
        val fake = FakeAnker(CHARGER_LIVE, CHARGER_SETTINGS, needsButton = true)
        val session = AnkerSession(fake, "t".repeat(40), "VN") {}
        val job = launch { runCatching { session.run(onAuthorized = {}, onTelemetry = {}) } }
        kotlinx.coroutines.delay(5_000)
        assertEquals("Press the button on the device to accept this phone.", session.hint.value)
        assertNull(session.device)
        fake.pressButton()
        kotlinx.coroutines.delay(1_000)
        assertNull(session.hint.value)
        assertEquals(Charger160, session.device)
        fake.drop()
        job.join()
    }

    @Test
    fun aMissedButtonEndsTheAttempt() = runTest {
        val session = AnkerSession(FakeAnker(CHARGER_LIVE, CHARGER_SETTINGS, needsButton = true), "t".repeat(40), "VN") {}
        // The next connection asks for the button again.
        assertEquals("Nobody pressed the button on the device", failure { session.run(onAuthorized = {}, onTelemetry = {}) })
    }

    @Test
    fun aRefusedPhoneEndsTheAttempt() = runTest {
        val fake = FakeAnker(CHARGER_LIVE, CHARGER_SETTINGS, needsButton = true)
        val session = AnkerSession(fake, "t".repeat(40), "VN") {}
        launch {
            kotlinx.coroutines.delay(5_000)
            fake.refuse()
        }
        assertEquals("The device refused this phone (status 4)", failure { session.run(onAuthorized = {}, onTelemetry = {}) })
    }

    @Test
    fun givesUpOnALinkWithOldKeys() = runTest {
        // The link comes from an earlier session, so the device cannot read the phone, and the phone cannot read it.
        val out = Channel<ByteArray>(Channel.UNLIMITED)
        val old = Keys(ByteArray(16) { 7 }, ByteArray(12) { 9 })
        val link = object : AnkerLink {
            override suspend fun write(packet: ByteArray) = Unit
            override suspend fun receive() = out.receive()
        }
        val telemetry = launch {
            while (true) {
                out.send(Packet(0x0F, 0x300, gcmSeal(old, "a2020450".unhex()), encrypted = true).encode())
                kotlinx.coroutines.delay(1_000)
            }
        }
        val end = withTimeoutOrNull(20_000) { runCatching { AnkerSession(link, "t".repeat(40), "VN") {}.run({}, {}) } }
        assertTrue(end?.exceptionOrNull() is IOException)
        telemetry.cancel()
    }

    @Test
    fun keepsAConfirmedChange() {
        val fake = FakeAnker(CHARGER_LIVE, CHARGER_SETTINGS)
        session(fake) { session ->
            session.set("brightness", 40)
            assertEquals(40, session.state.value.written["brightness"])
            val (_, params) = fake.received.last { it.first == 0x204 }
            assertEquals("0128", params.getValue(0xA2).hex())
            // The charger expects the time without a type byte.
            assertEquals(4, params.getValue(0xFE).size)
        }
    }

    @Test
    fun reportsARefusalAndKeepsTheOldValue() {
        val fake = FakeAnker(CHARGER_LIVE, CHARGER_SETTINGS) { _, _ -> bytes(0x05) }
        session(fake) { session ->
            assertEquals("The device refused the change (status 5)", failure { session.set("brightness", 40) })
            assertNull(session.state.value.written["brightness"])
            // The second attempt uses the other form of the time stamp.
            assertEquals(listOf(4, 5), fake.received.filter { it.first == 0x204 }.map { it.second.getValue(0xFE).size })
        }
    }

    @Test
    fun reportsSilence() = session(FakeAnker(CHARGER_LIVE, CHARGER_SETTINGS) { _, _ -> null }) { session ->
        assertEquals("The device did not confirm the change", failure { session.set("port0", 0) })
        assertNull(session.state.value.written["port0"])
    }

    @Test
    fun usesTheSecondLayoutForLimitsWhenTheFirstIsRefused() {
        val fake = FakeAnker(CHARGER_LIVE, CHARGER_SETTINGS) { _, params ->
            bytes(if (params.getValue(0xA2).hex() == "0104") 0 else 1)
        }
        session(fake) { session ->
            session.setLimits(listOf(80, 60, 20))
            assertEquals(3, session.state.value.written["mode"])
        }
    }

    @Test
    fun aChangeOnTheDeviceItselfShowsUp() {
        val fake = FakeAnker(CHARGER_LIVE, CHARGER_SETTINGS)
        session(fake) { session ->
            fake.push(0x302, "a202014b".unhex())
            // Firmware 0.0.5.2 sends some reports in plain text.
            fake.push(0x301, "a2020101".unhex(), encrypted = false)
            kotlinx.coroutines.delay(100)
            assertEquals(75, session.state.value.written["brightness"])
            assertEquals("Over-temperature protection is active.", session.fault.value)
        }
    }

    @Test
    fun refreshesTheSettingsOnItsOwn() {
        val fake = FakeAnker(BANK_LIVE, "aa=0132 af=0101")
        session(fake) { session ->
            assertEquals(Bank26k, session.device)
            val before = fake.received.count { it.first == 0x200 }
            kotlinx.coroutines.delay(31_000)
            assertEquals(before + 2, fake.received.count { it.first == 0x200 })
        }
    }

    @Test
    fun theBankReplyReplacesWrittenValues() {
        val fake = FakeAnker(BANK_LIVE, "aa=0132 af=0101")
        session(fake) { session ->
            // The bank confirms the command, but it reports 50 % afterward. The report wins.
            session.set("brightness", 80)
            session.set("proto1", 0)
            kotlinx.coroutines.delay(100)
            assertNull(session.state.value.written["brightness"])
            assertEquals(0, session.state.value.written["proto1"])
        }
    }

    @Test
    fun pictureLayoutsMatchTheReference() {
        // djui/ankered testScreensaverTLVLayoutsAndE1 gives the plain sizes: 47, 49, and 167 bytes.
        val transfer = PictureTransfer(Charger160, ByteArray(25_397) { 1 })
        fun size(vararg params: Pair<Int, ByteArray>, time: Int) = Tlv.build(*params).size + time
        assertEquals(47, size(*transfer.select.params, time = 7))
        assertEquals(49, size(*transfer.start.params, time = 7))
        assertEquals(167, size(*transfer.chunk(0).params, time = 0))
        assertEquals(163, transfer.chunks)
        assertEquals(listOf(false, true, true), listOf(8, 9, 162).map(transfer::isAcknowledged))
    }

    @Test
    fun sendsAPictureToTheCharger() {
        val jpeg = ByteArray(2_000) { it.toByte() }
        val stored = java.io.ByteArrayOutputStream()
        val fake = FakeAnker(CHARGER_LIVE, CHARGER_SETTINGS) { message, params ->
            when (message) {
                0x21F -> bytes(0x11)
                0x220 -> bytes(0)
                0x221 -> {
                    val index = params.getValue(0xA2).u16le(1)
                    stored.write(params.getValue(0xA3), 1, 156)
                    // 2000 bytes make 13 chunks. The device answers after the tenth and the last.
                    if (index == 9) bytes(0) else if (index == 12) bytes(0x10) else null
                }
                else -> bytes(0)
            }
        }
        val steps = mutableListOf<Float>()
        session(fake) { session -> session.sendPicture(jpeg) { steps += it } }
        assertArrayEquals(jpeg, stored.toByteArray().copyOf(jpeg.size))
        assertEquals(listOf(10 / 13f, 1f), steps)
        val crc = CRC32().apply { update(jpeg) }.value.toInt()
        assertArrayEquals(bytes(4) + le32(crc), fake.received.first { it.first == 0x21F }.second.getValue(0xA5))
    }

    @Test
    fun aPictureThatTheChargerHasNeedsNoTransfer() {
        val fake = FakeAnker(CHARGER_LIVE, CHARGER_SETTINGS)
        session(fake) { session -> session.sendPicture(ByteArray(500)) {} }
        assertTrue(fake.received.none { it.first == 0x220 || it.first == 0x221 })
    }

    @Test
    fun aFailedPictureTransferStops() {
        val fake = FakeAnker(CHARGER_LIVE, CHARGER_SETTINGS) { message, _ ->
            when (message) {
                0x21F -> bytes(0x11)
                0x221 -> bytes(0x03)
                else -> bytes(0)
            }
        }
        session(fake) { session ->
            assertEquals("The device refused the change (status 3)", failure { session.sendPicture(ByteArray(9_000) { 7 }) {} })
        }
        assertTrue(fake.received.count { it.first == 0x221 } <= 10)
    }

    @Test
    fun theBankShowsThePictureAfterItIsStored() {
        val fake = FakeAnker(BANK_LIVE, "aa=0132 af=0101")
        session(fake) { session -> session.sendPicture(ByteArray(300) { 3 }) {} }
        val order = fake.received.map { it.first }.filter { it != 0x200 && it != 0x20A }
        assertEquals(listOf(0x207, 0x220, 0x221, 0x221, 0x207), order)
        // The bank never gets a port command: A2 of message 0x207 would switch its screensaver.
        assertTrue(fake.received.filter { it.first == 0x207 }.all { 0xA2 !in it.second })
    }

    @Test
    fun aDroppedLinkFailsTheRunningCommand() {
        lateinit var fake: FakeAnker
        fake = FakeAnker(CHARGER_LIVE, CHARGER_SETTINGS) { _, _ -> fake.drop(); null }
        session(fake) { session -> assertNotNull(failure { session.set("port1", 0) }) }
    }
}
