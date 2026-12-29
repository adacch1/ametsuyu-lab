package app.chargehub

fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }

fun String.unhex(): ByteArray {
    require(length % 2 == 0) { "Hex text needs an even number of characters" }
    return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

fun ByteArray.u8(at: Int) = this[at].toInt() and 0xFF

fun ByteArray.u16le(at: Int) = u8(at) or (u8(at + 1) shl 8)

fun ByteArray.u16be(at: Int) = (u8(at) shl 8) or u8(at + 1)

fun le16(value: Int) = bytes(value, value shr 8)

fun le32(value: Int) = bytes(value, value shr 8, value shr 16, value shr 24)
