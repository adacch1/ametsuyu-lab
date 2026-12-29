// Frame format, TLV rules, and key constants follow flip-dots/SolixBLE (MIT License).
package app.chargehub.anker

import app.chargehub.bytes
import app.chargehub.u8
import app.chargehub.unhex
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object Channel {
    const val NEGOTIATION = 0x01
    const val SESSION = 0x0F
    const val APP = 0x11
}

/** One `ff09` frame. [message] is the 11-bit message type without the flag bits. */
class Packet(
    val channel: Int,
    val message: Int,
    val payload: ByteArray,
    val response: Boolean = false,
    val encrypted: Boolean = false,
    val fragmented: Boolean = false,
    val composer: Int = 0,
) {
    /** The message type with the response bit, as SolixBLE names commands (`0x300`, `0x801`). */
    val msgtype get() = message or (if (response) 0x800 else 0)

    fun encode(): ByteArray {
        val size = payload.size + 10
        val command = (if (fragmented) 0x8000 else 0) or (if (encrypted) 0x4000 else 0) or
            (if (response) 0x0800 else 0) or (message and 0x7FF)
        val out = bytes(0xFF, 0x09, size, size shr 8, 0x03, composer, channel, command shr 8, command) +
            payload + ByteArray(1)
        out[size - 1] = checksum(out, size - 1)
        return out
    }

    companion object {
        /** Returns null when [data] is not a complete frame with a valid checksum. */
        fun decode(data: ByteArray): Packet? {
            if (data.size < 10 || data.u8(0) != 0xFF || data.u8(1) != 0x09 || data.u8(4) != 0x03) return null
            val size = data.u8(2) or (data.u8(3) shl 8)
            if (size < 10 || size > data.size || checksum(data, size - 1) != data[size - 1]) return null
            val command = (data.u8(7) shl 8) or data.u8(8)
            return Packet(
                channel = data.u8(6),
                message = command and 0x7FF,
                payload = data.copyOfRange(9, size - 1),
                response = command and 0x0800 != 0,
                encrypted = command and 0x4000 != 0,
                fragmented = command and 0x8000 != 0,
                composer = data.u8(5),
            )
        }

        private fun checksum(data: ByteArray, count: Int): Byte {
            var x = 0
            for (i in 0 until count) x = x xor data[i].toInt()
            return x.toByte()
        }
    }
}

/** Parameters of a frame. A reply starts with a status byte; a push has none. */
class Tlv(val status: Int?, val params: Map<Int, ByteArray>) {
    operator fun get(tag: Int) = params[tag]

    companion object {
        /** Tags start at `0xa1`, so a lower first byte is a reply status. */
        fun parse(data: ByteArray): Tlv {
            var at = 0
            var status: Int? = null
            if (data.isNotEmpty() && data.u8(0) < 0xA1) {
                status = data.u8(0)
                at = 1
            }
            val params = LinkedHashMap<Int, ByteArray>()
            while (at + 2 <= data.size) {
                val end = at + 2 + data.u8(at + 1)
                if (end > data.size) break
                params[data.u8(at)] = data.copyOfRange(at + 2, end)
                at = end
            }
            return Tlv(status, params)
        }

        fun build(vararg params: Pair<Int, ByteArray>): ByteArray =
            params.fold(ByteArray(0)) { out, (tag, value) -> out + bytes(tag, value.size) + value }
    }
}

/** A session parameter value: one type byte, then the value. */
fun typed(type: Int, value: ByteArray) = bytes(type) + value

class Keys(val key: ByteArray, val nonce: ByteArray) {
    companion object {
        /** Seals the negotiation until the key exchange completes. */
        val STATIC = Keys("b8ff7422955d4eb6d554a2c470280559".unhex(), "6ba3e3f2f3a60f2971ce5d1f".unhex())

        /** The first 16 bytes of the ECDH secret are the key. The next 12 are the nonce. */
        fun fromSecret(secret: ByteArray) = Keys(secret.copyOfRange(0, 16), secret.copyOfRange(16, 28))
    }
}

private val AAD = "3322110077665544bbaa9988ffeeddcc".unhex()

// The protocol reuses one nonce for every frame, so each call needs its own Cipher instance.
private fun gcm(mode: Int, keys: Keys) = Cipher.getInstance("AES/GCM/NoPadding").apply {
    init(mode, SecretKeySpec(keys.key, "AES"), GCMParameterSpec(128, keys.nonce))
    updateAAD(AAD)
}

fun gcmSeal(keys: Keys, plain: ByteArray): ByteArray = gcm(Cipher.ENCRYPT_MODE, keys).doFinal(plain)

/** Throws `AEADBadTagException` when the tag does not match, or when [sealed] is too short to hold one. */
fun gcmOpen(keys: Keys, sealed: ByteArray): ByteArray {
    // The platform throws an unchecked exception for a short input, which would end the session.
    if (sealed.size < 16) throw AEADBadTagException("The message has no tag")
    return gcm(Cipher.DECRYPT_MODE, keys).doFinal(sealed)
}

/** A P-256 key pair for one negotiation. Public keys travel as X and Y, 32 bytes each. */
class Ecdh {
    private val pair = KeyPairGenerator.getInstance("EC")
        .apply { initialize(ECGenParameterSpec("secp256r1")) }
        .generateKeyPair()
    private val public = pair.public as ECPublicKey

    val publicBytes: ByteArray get() = fixed(public.w.affineX) + fixed(public.w.affineY)

    fun secret(devicePublic: ByteArray): ByteArray {
        require(devicePublic.size == 64) { "The device key has ${devicePublic.size} bytes, not 64" }
        val point = ECPoint(
            BigInteger(1, devicePublic.copyOfRange(0, 32)),
            BigInteger(1, devicePublic.copyOfRange(32, 64)),
        )
        val key = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, public.params))
        return KeyAgreement.getInstance("ECDH").apply {
            init(pair.private)
            doPhase(key, true)
        }.generateSecret()
    }

    private fun fixed(n: BigInteger): ByteArray {
        val raw = n.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else it }
        return ByteArray(32 - raw.size) + raw
    }
}
