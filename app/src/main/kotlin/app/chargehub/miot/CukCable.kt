// Property numbers and byte layout follow tsunglung/esphome-cuktech-ble (MIT License).
package app.chargehub.miot

import app.chargehub.DeviceView
import app.chargehub.INPUT
import app.chargehub.Port
import app.chargehub.u16be
import app.chargehub.u8
import app.chargehub.unhex

/** Live readings of the CUKTECH 10 Ultra 2-in-1 cable (C2C615U). Voltages in V, currents in A. */
data class CableState(
    val out1Volts: Double = 0.0,
    val out1Amps: Double = 0.0,
    val out2Volts: Double = 0.0,
    val out2Amps: Double = 0.0,
    val inputVolts: Double = 0.0,
    val inputAmps: Double = 0.0,
    val out1Active: Boolean = false,
    val out2Active: Boolean = false,
    /** Battery level that the attached device reports, or null when it reports none. */
    val out1Percent: Int? = null,
    val out2Percent: Int? = null,
)

object CukCable {
    const val SIID = 2
    const val PIID_STATUS = 5
    const val PIID_OUTPUTS = 12

    /** Returns [state] with the readings of [message] applied, or null when it carries none. */
    fun apply(state: CableState, message: MiMessage): CableState? {
        if (message.siid != SIID) return null
        return when (message.piid) {
            PIID_OUTPUTS -> record(message.value, 11)?.let {
                state.copy(
                    out1Volts = it.u16be(1) / 1000.0,
                    out1Amps = it.u16be(3) / 1000.0,
                    out2Volts = it.u16be(5) / 1000.0,
                    out2Amps = it.u16be(7) / 1000.0,
                )
            }
            PIID_STATUS -> record(message.value, 11)?.let {
                state.copy(
                    out1Active = it.u8(1) and 1 != 0,
                    out2Active = it.u8(1) and 2 != 0,
                    out1Percent = it.u8(3).takeIf { p -> p != 0xFF },
                    out2Percent = it.u8(4).takeIf { p -> p != 0xFF },
                    inputVolts = it.u16be(5) / 1000.0,
                    inputAmps = it.u16be(7) / 1000.0,
                )
            }
            else -> null
        }
    }

    /**
     * The cable sends each record as hexadecimal text. The last byte of a record is the sum
     * of the bytes before it.
     */
    private fun record(value: ByteArray, size: Int): ByteArray? {
        if (value.size < size * 2) return null
        val record = try {
            value.copyOf(size * 2).toString(Charsets.US_ASCII).unhex()
        } catch (e: NumberFormatException) {
            return null
        }
        val sum = record.dropLast(1).sumOf { it.toInt() and 0xFF } and 0xFF
        return record.takeIf { sum == record.u8(size - 1) }
    }
}

/** Turns the cable readings into port rows. The cable has no settings to change. */
fun cableView(s: CableState) = DeviceView(
    listOf(
        Port("Out 1", s.out1Volts, s.out1Amps, s.out1Volts * s.out1Amps, batteryPercent = s.out1Percent),
        Port("Out 2", s.out2Volts, s.out2Amps, s.out2Volts * s.out2Amps, batteryPercent = s.out2Percent),
        Port(INPUT, s.inputVolts, s.inputAmps, s.inputVolts * s.inputAmps, output = false),
    ),
)
