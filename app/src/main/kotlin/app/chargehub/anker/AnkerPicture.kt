// The A2687 transfer follows djui/ankered (MIT License).
package app.chargehub.anker

import app.chargehub.bytes
import app.chargehub.le16
import app.chargehub.le32
import java.util.zip.CRC32

/** Both models show square pictures of this size. */
const val PICTURE_SIZE = 240

/** The device acknowledges every tenth chunk and the last one. */
const val PICTURE_WINDOW = 10

/** The last chunk returns this status when the device has stored the picture. */
const val PICTURE_STORED = 0x10

/** The select command returns this status when the device does not have the picture yet. */
const val PICTURE_MISSING = 0x11

/** The messages that move one JPEG picture to a device. */
class PictureTransfer(device: AnkerDevice, private val jpeg: ByteArray) {
    private val onBank = device == Bank26k
    private val crc = CRC32().apply { update(jpeg) }.value.toInt()

    // The bank accepts IDs from 1001 to 65000. The charger takes the checksum as the ID.
    private val id = if (onBank) 1001 + Integer.remainderUnsigned(crc, 63_999) else crc
    private val chunkSize = if (onBank) 192 else 156
    private val action = 0xA1 to bytes(0x21)

    init {
        require(jpeg.isNotEmpty() && jpeg.size <= 65_534) { "The picture is larger than 64 KB" }
    }

    val chunks = (jpeg.size + chunkSize - 1) / chunkSize

    /** Selects the picture. A device that has it returns 0, and the transfer is not needed. */
    val select = if (onBank) {
        AnkerCommand(0x207, action, 0xA3 to bytes(1, 2), 0xA4 to typed(4, le32(id)))
    } else {
        AnkerCommand(
            0x21F, action,
            0xA3 to bytes(1, 3),
            0xA4 to typed(4, le32(id)),
            0xA5 to typed(4, le32(crc)),
            0xFD to typed(0, "SmallChargingUrl".toByteArray()),
            typedTime = true,
        )
    }

    val start = if (onBank) {
        AnkerCommand(
            0x220, action,
            0xA2 to bytes(1, 0),
            0xA3 to typed(3, le32(id)),
            0xA4 to typed(3, le32(crc)),
            0xA5 to typed(3, le32(jpeg.size)),
            0xA6 to bytes(1, PICTURE_WINDOW),
            0xA7 to typed(2, le16(chunkSize)),
            0xA8 to typed(2, le16(chunks)),
            0xA9 to typed(4, "1234567890123456".toByteArray()),
            typedTime = true,
        )
    } else {
        AnkerCommand(
            0x220, action,
            0xA2 to bytes(1, 1),
            0xA3 to typed(4, le32(id)),
            0xA4 to typed(4, le32(crc)),
            0xA5 to typed(3, le32(jpeg.size)),
            0xA6 to bytes(1, PICTURE_WINDOW),
            0xA7 to typed(2, le16(chunkSize)),
            0xA8 to typed(2, le16(chunks)),
            typedTime = true,
        )
    }

    /** Whether the chunk commands carry a time stamp. */
    val timedChunks = onBank

    fun chunk(index: Int): AnkerCommand {
        val from = index * chunkSize
        val part = jpeg.copyOfRange(from, minOf(from + chunkSize, jpeg.size)).copyOf(chunkSize)
        return AnkerCommand(0x221, action, 0xA2 to typed(2, le16(index)), 0xA3 to typed(4, part), typedTime = true)
    }

    fun isAcknowledged(index: Int) = index == chunks - 1 || (index + 1) % PICTURE_WINDOW == 0
}
