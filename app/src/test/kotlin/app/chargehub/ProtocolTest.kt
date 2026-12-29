package app.chargehub

import app.chargehub.anker.Ecdh
import app.chargehub.anker.Keys
import app.chargehub.anker.Packet
import app.chargehub.anker.Tlv
import app.chargehub.anker.gcmOpen
import app.chargehub.anker.gcmSeal
import app.chargehub.anker.typed
import app.chargehub.miot.CableState
import app.chargehub.miot.CukCable
import app.chargehub.miot.MiMessage
import app.chargehub.miot.ccmOpen
import app.chargehub.miot.ccmSeal
import app.chargehub.miot.hkdfSha256
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Anker vectors come from the SolixBLE test suite, recorded on a Prime Charger 160W. */
class ProtocolTest {
    @Test
    fun ankerPacketRoundTrip() {
        val raw = "ff091b00030001080300a10102a202fd00a30144a40101a50102ff".unhex()
        val packet = Packet.decode(raw)!!
        assertEquals(0x01, packet.channel)
        assertEquals(0x803, packet.msgtype)
        assertTrue(packet.response && !packet.encrypted && !packet.fragmented)
        val reply = Tlv.parse(packet.payload)
        assertEquals(0, reply.status)
        assertEquals(253, reply[0xA2]!!.u16le(0))
        assertEquals("44", reply[0xA3]!!.hex())
        assertArrayEquals(raw, Packet(0x01, 0x003, packet.payload, response = true).encode())
        assertNull(Packet.decode(raw.copyOf().also { it[10]++ }))
    }

    @Test
    fun ankerSessionKeysOpenARecordedFrame() {
        val packet = Packet.decode(
            ("ff094000030001402257ec69586f3500c8f858e0ba047f237f4e2ed8c50d2f39ba3587e4010275bea2224293" +
                "6f08788849272fb3f4cf7493be4a60bb9c9f0693").unhex(),
        )!!
        val keys = Keys.fromSecret("09486817d949a232b58b47a43cc72d045a617a26f3999d30e1d27e38eae52265".unhex())
        val plain = gcmOpen(keys, packet.payload)
        assertEquals("a104f079b569a30400000000a518474d54304253542c4d332e352e302f312c4d31302e352e30", plain.hex())
        assertArrayEquals(packet.payload, gcmSeal(keys, plain))
    }

    @Test
    fun ankerStaticKeysOpenTheFirstReply() {
        val packet = Packet.decode("ff091e000300014801ab273ed3e27270c3f4d676ac7d69a00572793732a6".unhex())!!
        assertTrue(packet.encrypted && packet.response)
        val reply = Tlv.parse(gcmOpen(Keys.STATIC, packet.payload))
        assertEquals(0, reply.status)
        assertEquals(1, reply[0xA1]!!.size)
    }

    @Test
    fun ankerCommandParametersMatchTheLibrary() {
        val portOn = Tlv.build(0xA1 to bytes(0x21), 0xA2 to typed(1, bytes(0)), 0xA3 to typed(1, bytes(1)))
        assertEquals("a10121a2020100a3020101", portOn.hex())
    }

    @Test
    fun ecdhBothSidesAgree() {
        val a = Ecdh()
        val b = Ecdh()
        assertEquals(64, a.publicBytes.size)
        assertArrayEquals(a.secret(b.publicBytes), b.secret(a.publicBytes))
    }

    @Test
    fun hkdfMatchesRfc5869() {
        val out = hkdfSha256(
            ikm = ByteArray(22) { 0x0b },
            salt = "000102030405060708090a0b0c".unhex(),
            info = "f0f1f2f3f4f5f6f7f8f9".unhex(),
            length = 42,
        )
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", out.hex())
    }

    @Test
    fun ccmMatchesRfc3610() {
        val key = "c0c1c2c3c4c5c6c7c8c9cacbcccdcecf".unhex()
        val nonce = "00000003020100a0a1a2a3a4a5".unhex()
        val aad = "0001020304050607".unhex()
        val plain = "08090a0b0c0d0e0f101112131415161718191a1b1c1d1e".unhex()
        val sealed = ccmSeal(key, nonce, plain, 8, aad)
        assertEquals("588c979a61c663d2f066d0c2c0f989806d5f6b61dac38417e8d12cfdf926e0", sealed.hex())
        assertArrayEquals(plain, ccmOpen(key, nonce, sealed, 8, aad))
    }

    @Test
    fun ccmRejectsAChangedMessage() {
        val key = ByteArray(16) { it.toByte() }
        val nonce = ByteArray(12) { (it * 3).toByte() }
        val sealed = ccmSeal(key, nonce, "cable".toByteArray(), 4)
        assertEquals(9, sealed.size)
        assertArrayEquals("cable".toByteArray(), ccmOpen(key, nonce, sealed, 4))
        assertNull(ccmOpen(key, nonce, sealed.also { it[0]++ }, 4))
    }

    @Test
    fun cableOutputReadings() {
        // Out 1 at 20.000 V and 2.500 A, out 2 at 5.000 V and 0.500 A.
        val record = bytes(0, 0x4E, 0x20, 0x09, 0xC4, 0x13, 0x88, 0x01, 0xF4, 0)
        val sum = record.sumOf { it.toInt() and 0xFF } and 0xFF
        val text = (record + bytes(sum)).hex().toByteArray()
        val header = bytes(0, 0x20, 1, 0, MiMessage.CHANGED, 1, CukCable.SIID, CukCable.PIID_OUTPUTS, 0, 0, 0)
        val state = CukCable.apply(CableState(), MiMessage.parse(header + text)!!)!!
        assertEquals(20.0, state.out1Volts, 1e-9)
        assertEquals(2.5, state.out1Amps, 1e-9)
        assertEquals(5.0, state.out2Volts, 1e-9)
        assertEquals(0.5, state.out2Amps, 1e-9)

        val broken = (record + bytes(sum + 1)).hex().toByteArray()
        assertNull(CukCable.apply(CableState(), MiMessage.parse(header + broken)!!))
    }
}
