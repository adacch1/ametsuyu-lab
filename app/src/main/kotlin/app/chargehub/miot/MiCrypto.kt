package app.chargehub.miot

import app.chargehub.bytes
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

/** HKDF with SHA-256 (RFC 5869). */
fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
    val prk = hmacSha256(salt, ikm)
    var block = ByteArray(0)
    var out = ByteArray(0)
    var counter = 1
    while (out.size < length) {
        block = hmacSha256(prk, block + info + bytes(counter++))
        out += block
    }
    return out.copyOf(length)
}

/**
 * AES-CCM (RFC 3610). Android and the JDK ship no CCM cipher, so this builds it from AES
 * block encryption.
 *
 * @return the ciphertext followed by the tag
 */
fun ccmSeal(
    key: ByteArray,
    nonce: ByteArray,
    plain: ByteArray,
    tagSize: Int,
    aad: ByteArray = ByteArray(0),
): ByteArray {
    val aes = aes(key)
    val tag = ccmTag(aes, nonce, plain, tagSize, aad)
    return ccmCtr(aes, nonce, plain) + xor(tag, aes.doFinal(counterBlock(nonce, 0)), tagSize)
}

/** Returns the plaintext, or null when the tag does not match. */
fun ccmOpen(
    key: ByteArray,
    nonce: ByteArray,
    sealed: ByteArray,
    tagSize: Int,
    aad: ByteArray = ByteArray(0),
): ByteArray? {
    if (sealed.size < tagSize) return null
    val aes = aes(key)
    val plain = ccmCtr(aes, nonce, sealed.copyOf(sealed.size - tagSize))
    val expected = xor(ccmTag(aes, nonce, plain, tagSize, aad), aes.doFinal(counterBlock(nonce, 0)), tagSize)
    val given = sealed.copyOfRange(sealed.size - tagSize, sealed.size)
    return if (java.security.MessageDigest.isEqual(expected, given)) plain else null
}

private fun aes(key: ByteArray) =
    Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }

/** The nonce takes 15 - L bytes of each block; the counter or length takes the last L bytes. */
private fun counterBlock(nonce: ByteArray, counter: Int, flags: Int = 14 - nonce.size): ByteArray {
    val block = ByteArray(16)
    block[0] = flags.toByte()
    nonce.copyInto(block, 1)
    for (i in 0 until minOf(4, 15 - nonce.size)) block[15 - i] = (counter ushr (8 * i)).toByte()
    return block
}

private fun ccmTag(aes: Cipher, nonce: ByteArray, plain: ByteArray, tagSize: Int, aad: ByteArray): ByteArray {
    val flags = (if (aad.isEmpty()) 0 else 0x40) or ((tagSize - 2) / 2 shl 3) or (14 - nonce.size)
    var mac = aes.doFinal(counterBlock(nonce, plain.size, flags))
    val header = if (aad.isEmpty()) aad else bytes(aad.size shr 8, aad.size) + aad
    for (data in listOf(header, plain)) {
        for (at in data.indices step 16) {
            val block = data.copyOfRange(at, minOf(at + 16, data.size)).copyOf(16)
            mac = aes.doFinal(xor(mac, block, 16))
        }
    }
    return mac.copyOf(tagSize)
}

private fun ccmCtr(aes: Cipher, nonce: ByteArray, data: ByteArray): ByteArray {
    val out = ByteArray(data.size)
    for (at in data.indices step 16) {
        val stream = aes.doFinal(counterBlock(nonce, at / 16 + 1))
        for (i in at until minOf(at + 16, data.size)) out[i] = (data[i].toInt() xor stream[i - at].toInt()).toByte()
    }
    return out
}

private fun xor(a: ByteArray, b: ByteArray, count: Int) = ByteArray(count) { (a[it].toInt() xor b[it].toInt()).toByte() }
