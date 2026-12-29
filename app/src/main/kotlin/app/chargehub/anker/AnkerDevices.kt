// Fields and commands of the A2687 follow djui/ankered and qzz0518/Charker (MIT License).
// Charker wins where the two differ, because its author checked those fields on hardware.
// Telemetry of the A110A follows flip-dots/SolixBLE and thomluther/anker-solix-api (MIT License).
package app.chargehub.anker

import app.chargehub.Battery
import app.chargehub.Control
import app.chargehub.ControlGroup
import app.chargehub.DeviceView
import app.chargehub.Limit
import app.chargehub.Model
import app.chargehub.Port
import app.chargehub.PowerLimits
import app.chargehub.bytes
import app.chargehub.hex
import app.chargehub.le32
import app.chargehub.u16le
import app.chargehub.u8

/**
 * A command for the session channel. [typedTime] selects how the time stamp travels: with a type
 * byte, or as four plain bytes. A device ignores or refuses a command with the other form.
 */
class AnkerCommand(val message: Int, vararg val params: Pair<Int, ByteArray>, val typedTime: Boolean = false)

/**
 * What a device reported in this session.
 *
 * @property live the latest telemetry message.
 * @property settings the latest reply to message `0x200`.
 * @property written values that the device confirmed after a write, by control ID.
 */
class AnkerState(
    val live: Map<Int, ByteArray> = emptyMap(),
    val settings: Map<Int, ByteArray> = emptyMap(),
    val written: Map<String, Int> = emptyMap(),
)

/** The message map of one model. Message numbers mean different things on different models. */
sealed interface AnkerDevice {
    val model: Model

    fun view(state: AnkerState): DeviceView

    /** Returns the commands that set control [id], in order. Throws when this model has no such control or value. */
    fun commands(id: String, value: Int, state: AnkerState = AnkerState()): List<AnkerCommand>

    /** Returns the ways to write power limits. Send the next one when the device refuses the one before it. */
    fun limitCommands(watts: List<Int>): List<AnkerCommand>

    /** Returns the control and the value that a pushed [message] reports, or null. */
    fun event(message: Int, params: Map<Int, ByteArray>): Pair<String, Int>? = null

    /** Returns the fault that a pushed [message] reports, or null. */
    fun fault(message: Int, params: Map<Int, ByteArray>): String? = null

    /** Returns the known values after the device confirmed [value] for control [id]. */
    fun written(id: String, value: Int, state: AnkerState): Map<String, Int> = state.written + (id to value)

    /** Returns the known values after the device confirmed power limits. */
    fun writtenLimits(watts: List<Int>, state: AnkerState): Map<String, Int> =
        state.written + watts.mapIndexed { i, w -> "limit$i" to w } + ("mode" to 3)

    /** Returns the written values that a new settings reply does not replace. */
    fun keepWritten(written: Map<String, Int>, settings: Map<Int, ByteArray>): Map<String, Int> = written

    /** Returns the written values that the device never reports. The app stores them for the next connection. */
    fun unreported(written: Map<String, Int>): Map<String, Int>
}

/** Applies the limits that the device confirmed. Neither model reports its limits. */
private fun PowerLimits.known(state: AnkerState) =
    with(limits.mapIndexed { i, limit -> state.written["limit$i"] ?: limit.watts })

/** Clears the readings of a port with status 0. Such a port is idle, but its power field can keep the last value. */
private fun ByteArray.idleAsZero() = if (u8(1) == 0) copyOf(2).copyOf(size) else this

/**
 * Makes a port from each sample. Commands and rules count the places, so a port that a message leaves out keeps its place as an
 * idle one. Otherwise, a command for C1 would reach C2.
 */
private fun inPlace(samples: List<ByteArray?>, port: (Int, ByteArray) -> Port) =
    if (samples.all { it == null }) emptyList() else samples.mapIndexed { i, sample -> port(i, (sample ?: ByteArray(8)).idleAsZero()) }

/** Selects the model from the shape of a telemetry message. The power bank alone sends port readings in A8. */
fun ankerDevice(live: Map<Int, ByteArray>): AnkerDevice? = when {
    (live[0xA8]?.size ?: 0) >= 8 -> Bank26k
    listOf(0xA5, 0xA6, 0xA7).any { (live[it]?.size ?: 0) == 8 } -> Charger160
    else -> null
}

private val ACTION = 0xA1 to bytes(0x21)

private fun one(message: Int, value: Int, tag: Int = 0xA2) = AnkerCommand(message, ACTION, tag to bytes(1, value))

/** Reads a one-byte setting, with or without its type byte. */
private fun Map<Int, ByteArray>.byte(tag: Int): Int? = this[tag]?.let {
    when (it.size) {
        1 -> it.u8(0)
        2 -> it.u8(1)
        else -> null
    }
}

private fun check(control: Control?, id: String, value: Int) {
    val ok = when (control) {
        is Control.Toggle -> value in 0..1
        is Control.Choice -> control.options.any { it.first == value }
        is Control.Level -> value in control.range
        null -> false
    }
    require(ok) { "This device does not accept $value for $id" }
}

private val LANGUAGES = listOf(0 to "English", 1 to "Chinese", 2 to "Japanese", 3 to "German")
private val TIMEOUTS = listOf(0 to "30 s", 1 to "1 min", 2 to "5 min", 3 to "30 min")

/** The product types in the advertisements of Anker devices. */
private val ANKER_TYPES = mapOf("b405" to Model.CHARGER_160, "b404" to Model.BANK_26K)

/** The first letters of the serial number, which an Anker device advertises as its name. */
private val ANKER_SERIALS = mapOf("ASHDJW" to Model.CHARGER_160, "AFYDKP" to Model.BANK_26K)

/**
 * Recognizes a device before the connection, by the [record] in its advertisement or by its [name].
 * The record holds a version, the address, a flag, the product type, and then the code of the variant.
 */
fun ankerModel(record: ByteArray?, name: String): Model? =
    record?.takeIf { it.size >= 10 }?.let { ANKER_TYPES[it.copyOfRange(8, 10).hex()] } ?: ANKER_SERIALS[name.take(6)]

/** The Prime Charger 160W (A2687). */
data object Charger160 : AnkerDevice {
    override val model = Model.CHARGER_160
    private const val PORTS = 3
    private const val MODE_CUSTOM = 3

    override fun view(state: AnkerState): DeviceView {
        val devices = usbIds(state.live[0xB4] ?: state.settings[0xB4])
        // Longer values are sample histories, not readings.
        val samples = (0 until PORTS).map { i -> state.live[0xA5 + i]?.takeIf { it.size == 8 } }
        val ports = inPlace(samples) { i, v ->
            val volts = sample(v, 2)?.let { it / 1000.0 }
            val amps = sample(v, 4)?.let { it / 1000.0 }
            val reported = sample(v, 6)?.let { it / 100.0 } ?: 0.0
            // The power field can hold the negotiated rating, so measure from volts and amps.
            val watts = if (volts != null && amps != null && volts > 0 && amps > 0) volts * amps else reported
            // Switch, timer state, timer length, time left, cable, protocol.
            val control = (state.live[0xAC + i] ?: state.settings[0xAC + i])?.takeIf { it.size >= 13 }
            Port(
                label = "C${i + 1}",
                volts = volts ?: 0.0,
                amps = amps ?: 0.0,
                watts = watts,
                on = control?.let { it.u8(1) != 0 } ?: state.written["port$i"]?.let { it != 0 },
                timerSeconds = control?.takeIf { it.u8(2) == 1 }?.let { it.u16le(7) or (it.u16le(9) shl 16) },
                cable = control?.let { CABLES[it.u8(11)] },
                device = devices.getOrNull(i),
                protocol = control?.let { PROTOCOLS[it.u8(12)] },
            )
        }
        return DeviceView(ports, groups(state), LIMITS.known(state))
    }

    private fun sample(value: ByteArray, at: Int): Int? = value.u16le(at).takeIf { it != 0xFFFF }

    private fun groups(state: AnkerState): List<ControlGroup> {
        // The charger answers 0x200 with the values from the start of the session, so a confirmed write is newer.
        fun value(id: String, tag: Int) = state.written[id] ?: state.settings.byte(tag)
        val mode = state.written["mode"] ?: when (state.settings.byte(0xAA)) {
            0 -> 0
            2, 4 -> MODE_CUSTOM
            // 1 is a standard mode, but the charger does not report which of the two.
            else -> null
        }
        return listOf(
            ControlGroup(
                "Charging mode",
                listOf(
                    Control.Choice(
                        "mode", "Power sharing",
                        listOf(0 to "AI", 1 to "C1 priority", 2 to "Dual laptop", MODE_CUSTOM to "Custom"), mode,
                        "The charger does not report which standard mode is active until you select one here.",
                    ),
                ),
            ),
            ControlGroup(
                "Display",
                listOf(
                    Control.Level("brightness", "Brightness", value("brightness", 0xA9), 25..100, 5, "%"),
                    Control.Choice("timeout", "Screen off after", TIMEOUTS + (4 to "12 h"), value("timeout", 0xA8)),
                    Control.Choice(
                        "orientation", "Orientation",
                        listOf(0 to "Up", 1 to "Left", 2 to "Down", 3 to "Right"), value("orientation", 0xAF),
                    ),
                    Control.Toggle("rotate", "Rotate automatically", value("rotate", 0xB2)?.let { it == 1 }),
                    Control.Choice(
                        "language", "Language", LANGUAGES, state.written["language"],
                        "The charger does not report its language.",
                    ),
                ),
            ),
        )
    }

    override fun commands(id: String, value: Int, state: AnkerState): List<AnkerCommand> {
        val port = id.lastOrNull()?.digitToIntOrNull()?.takeIf { it < PORTS }
        if (port != null && id == "port$port") {
            require(value in 0..1)
            return listOf(AnkerCommand(0x207, ACTION, 0xA2 to bytes(1, port), 0xA3 to bytes(1, value)))
        }
        if (port != null && id == "timer$port") {
            require(value in 0..MAX_TIMER) { "A timer runs for up to 24 hours" }
            return listOf(AnkerCommand(0x209, ACTION, 0xA2 to bytes(1, port), 0xA3 to typed(4, le32(value))))
        }
        check(groups(state).flatMap { it.controls }.find { it.id == id }, id, value)
        return when (id) {
            "language" -> listOf(one(0x202, value))
            "timeout" -> listOf(one(0x203, value))
            "brightness" -> listOf(one(0x204, value))
            "orientation" -> listOf(one(0x20B, value))
            "rotate" -> listOf(one(0x20D, value))
            "mode" -> when (value) {
                0 -> listOf(one(0x206, 0))
                1 -> listOf(one(0x206, 1), one(0x205, 0))
                2 -> listOf(one(0x206, 1), one(0x205, 1))
                else -> throw IllegalArgumentException("Set the power limits to use the custom mode")
            }
            else -> throw IllegalArgumentException("This device has no control $id")
        }
    }

    override fun limitCommands(watts: List<Int>): List<AnkerCommand> {
        val limits = LIMITS.with(watts)
        limits.problem()?.let { throw IllegalArgumentException(it) }
        val split = 0xA3 to typed(4, bytes(1, 0, *watts.toIntArray()))
        val protocols = typed(4, bytes(0x3B, 0, 0, 0x3B, 0, 0, 0x3B, 0, 0))
        return listOf(
            AnkerCommand(0x206, ACTION, 0xA2 to bytes(1, 2), split),
            AnkerCommand(0x206, ACTION, 0xA2 to bytes(1, 4), split, 0xA4 to protocols),
        )
    }

    override fun unreported(written: Map<String, Int>) = written.filterKeys { it.startsWith("limit") || it == "language" }

    override fun event(message: Int, params: Map<Int, ByteArray>): Pair<String, Int>? {
        val value = params.byte(0xA2) ?: return null
        return when (message) {
            0x302 -> "brightness" to value
            0x303 -> when (value) {
                0 -> "mode" to 0
                2, 4 -> "mode" to MODE_CUSTOM
                else -> null
            }
            0x304 -> "timeout" to value
            0x30B -> "language" to value
            else -> null
        }
    }

    override fun fault(message: Int, params: Map<Int, ByteArray>): String? {
        if (message != 0x301) return null
        return when (val code = params.byte(0xA2) ?: 0) {
            0 -> null
            1 -> "Over-temperature protection is active."
            2 -> "A port has a problem. Unplug its device."
            else -> "The charger reports fault $code."
        }
    }

    private val LIMITS = PowerLimits(
        limits = listOf(Limit("C1", 100, 15, 140), Limit("C2", 45, 15, 140), Limit("C3", 15, 15, 140)),
        totalOut = 160,
        presets = listOf(
            "Balanced" to listOf(65, 50, 45),
            "C1 first" to listOf(140, 20, 0),
            "Cool" to listOf(45, 30, 20),
        ),
    )
    private val CABLES = mapOf(0 to "60 W cable", 1 to "100 W cable", 2 to "240 W cable")
    private val PROTOCOLS = mapOf(
        1 to "Apple PD", 2 to "Samsung fast charge", 3 to "Samsung super fast charge",
        5 to "Huawei SCP", 6 to "Xiaomi HyperCharge",
    )
}

/** The Prime Power Bank 26K (A110A). */
data object Bank26k : AnkerDevice {
    override val model = Model.BANK_26K

    /** The rated energy in Wh. */
    const val RATED_WH = 99.75

    /** The port status of a port that charges the device itself. */
    private const val PORT_INPUT = 2

    private const val MODE_AI = 0
    private const val MODE_CUSTOM = 3

    /** The settings reply is live. It covers everything except the protocol switches and the limits. */
    override fun keepWritten(written: Map<String, Int>, settings: Map<Int, ByteArray>): Map<String, Int> {
        val custom = settings.byte(0xAF) == MODE_CUSTOM
        return written.filterKeys { it.startsWith("proto") || (custom && (it.startsWith("limit") || it.startsWith("old"))) }
    }

    override fun unreported(written: Map<String, Int>) =
        written.filterKeys { it.startsWith("proto") || it.startsWith("limit") || it.startsWith("old") }

    private fun mode(state: AnkerState) = state.written["mode"] ?: state.settings.byte(0xAF)?.takeIf { it <= MODE_CUSTOM }

    /**
     * The bank has no switches. A limit of 0 W turns a flow off, and only the custom mode has limits.
     * The limits hold C1 out, C1 in, C2 out, C2 in, and A out.
     *
     * To undo a switch exactly, the written values keep the limits from before it as `old0`, `old1`, and so on,
     * and the mode from before the first switch as `oldMode`.
     */
    private val SWITCHES = mapOf("port0" to listOf(0), "port1" to listOf(2), "charge" to listOf(1, 3))

    private fun limits(state: AnkerState): List<Int> =
        (if (mode(state) == MODE_CUSTOM) LIMITS.known(state) else LIMITS).limits.map { it.watts }

    /** Returns the limits after a switch, or null when the flow is in that state already. */
    private fun switched(id: String, on: Boolean, state: AnkerState): List<Int>? {
        val now = limits(state)
        val own = SWITCHES.getValue(id)
        if (own.any { now[it] > 0 } == on) return null
        return now.mapIndexed { i, watts ->
            when {
                i !in own -> watts
                on -> state.written["old$i"] ?: LIMITS.limits[i].watts
                else -> 0
            }
        }
    }

    /** Returns the mode to go back to when [watts] undo the last switch, or null when the custom mode has to stay. */
    private fun earlierMode(watts: List<Int>, state: AnkerState): Int? =
        state.written["oldMode"]?.takeIf { watts == LIMITS.limits.map { it.watts } }

    override fun written(id: String, value: Int, state: AnkerState): Map<String, Int> {
        val base = state.written.filterKeys { !it.startsWith("limit") && !it.startsWith("old") }
        if (id == "mode") return base + (id to value)
        if (id !in SWITCHES) return super.written(id, value, state)
        val watts = switched(id, value == 1, state) ?: return state.written
        earlierMode(watts, state)?.let { return base + ("mode" to it) }
        val old = if (value == 1) emptyMap() else SWITCHES.getValue(id).associate { "old$it" to limits(state)[it] }
        val before = mode(state)?.takeIf { it != MODE_CUSTOM }?.let { mapOf("oldMode" to it) }.orEmpty()
        return super.writtenLimits(watts, state) + old + before
    }

    /** Limits from the owner replace everything that a switch would bring back. */
    override fun writtenLimits(watts: List<Int>, state: AnkerState): Map<String, Int> =
        super.writtenLimits(watts, state).filterKeys { !it.startsWith("old") }

    override fun view(state: AnkerState): DeviceView {
        val live = state.live
        // Byte 0 is the parameter type. Voltage, current, and power are in tenths of a unit.
        val tags = listOf(0xA8, 0xA9, 0xAC)
        val ports = inPlace(tags.map { tag -> live[tag]?.takeIf { it.size >= 8 } }) { i, v ->
            val tag = tags[i]
            fun tenths(at: Int) = v.u16le(at).takeIf { it != 0xFFFF }?.let { it / 10.0 } ?: 0.0
            val output = v.u8(1) != PORT_INPUT
            // A switch turns the output off. The "charge" control covers a port that charges the bank.
            val limit = when (tag) { 0xA8 -> "limit0"; 0xA9 -> "limit2"; else -> null }?.takeIf { output }
            Port(
                listOf("C1", "C2", "A")[i], tenths(2), tenths(4), tenths(6),
                output = output,
                on = limit?.let { if (mode(state) == MODE_CUSTOM) state.written[it]?.let { w -> w > 0 } else true },
            )
        }
        val battery = live[0xA2]?.takeIf { it.size >= 2 }?.let { v ->
            Battery(
                percent = v.u8(1),
                health = state.settings.byte(0xA9)?.takeIf { it in 1..100 },
                cycles = state.settings[0xBE]?.takeIf { it.size >= 3 }?.u16le(1),
                minutesLeft = live[0xA3]?.takeIf { it.size >= 4 }?.let { it.u8(2) * 60 + it.u8(3) }?.takeIf { it > 0 },
                inWatts = flow(live[0xA5]),
                outWatts = flow(live[0xA6]),
            )
        }
        val celsius = live[0xAF]?.takeIf { it.size >= 2 }?.get(1)?.toInt()
        return DeviceView(ports, groups(state), LIMITS.known(state), battery, celsius)
    }

    /** Reads a power flow: the type, whether it is active, and tenths of a watt. */
    private fun flow(value: ByteArray?): Double? =
        value?.takeIf { it.size >= 4 }?.u16le(2)?.toShort()?.let { maxOf(0.0, it / 10.0) }

    private fun groups(state: AnkerState): List<ControlGroup> {
        val s = state.settings
        val screen = s.byte(0xAB)
        val saver = (s[0xE1] ?: s[0xAE])?.let { if (it.size > 1) it.u8(1) else null }
        fun toggle(id: String, title: String, reported: Boolean?, help: String? = null) =
            Control.Toggle(id, title, state.written[id]?.let { it == 1 } ?: reported, help)
        return listOf(
            ControlGroup(
                "Charging mode",
                listOf(
                    Control.Choice(
                        "mode", "Power sharing",
                        listOf(MODE_AI to "AI", 1 to "Performance", 2 to "Longevity", MODE_CUSTOM to "Custom"), mode(state),
                    ),
                    Control.Toggle(
                        "charge", "Allow charging",
                        when (mode(state)) {
                            null -> null
                            MODE_CUSTOM -> state.written["limit1"]?.let { it > 0 || state.written["limit3"] != 0 }
                            else -> true
                        },
                        "Off keeps the battery at its level while the bank stays plugged in.",
                    ),
                ),
            ),
            ControlGroup(
                "Display",
                listOf(
                    Control.Level("brightness", "Brightness", state.written["brightness"] ?: s.byte(0xAA), 20..100, 5, "%"),
                    Control.Choice(
                        "timeout", "Screen off after", TIMEOUTS,
                        state.written["timeout"] ?: screen?.let { it and 0x0F }?.takeIf { it <= 3 },
                    ),
                    toggle("alwaysOn", "Keep on while charging", screen?.let { it and 0x80 != 0 }),
                    toggle("saver", "Screensaver", saver?.let { it and 0x80 != 0 }),
                    Control.Choice("language", "Language", LANGUAGES, state.written["language"] ?: s.byte(0xAD)?.takeIf { it <= 3 }),
                ),
            ),
            ControlGroup(
                "Fast-charge protocols",
                PROTOCOLS.mapIndexed { i, title ->
                    val help = "The power bank does not report these switches.".takeIf { i == 0 }
                    toggle("proto$i", title, null, help)
                },
            ),
        )
    }

    override fun commands(id: String, value: Int, state: AnkerState): List<AnkerCommand> {
        if (id in SWITCHES) {
            require(value in 0..1)
            // Without the mode, the app could not go back to it later.
            check(mode(state) != null) { "The power bank has not reported its mode yet" }
            val watts = switched(id, value == 1, state) ?: return emptyList()
            return earlierMode(watts, state)?.let { listOf(one(0x205, it)) } ?: limitCommands(watts)
        }
        check(groups(state).flatMap { it.controls }.find { it.id == id }, id, value)
        return when (id) {
            "mode" -> {
                require(value != MODE_CUSTOM) { "Set the power limits to use the custom mode" }
                listOf(one(0x205, value))
            }
            "brightness" -> listOf(one(0x204, value))
            "timeout" -> listOf(one(0x203, value))
            "alwaysOn" -> listOf(one(0x203, value, tag = 0xA3))
            "saver" -> listOf(one(0x207, value))
            "language" -> listOf(one(0x202, value))
            else -> {
                // One command carries all four switches. A switch counts as on until the owner turns it off.
                val bits = PROTOCOLS.indices.map { if (id == "proto$it") value else state.written["proto$it"] ?: 1 }
                val masks = bytes(bits[0] or (bits[1] shl 1), 0, bits[2] or (bits[3] shl 1), 0)
                listOf(AnkerCommand(0x21D, ACTION, 0xA2 to typed(4, masks), typedTime = true))
            }
        }
    }

    override fun limitCommands(watts: List<Int>): List<AnkerCommand> {
        LIMITS.with(watts).problem()?.let { throw IllegalArgumentException(it) }
        return listOf(AnkerCommand(0x205, ACTION, 0xA2 to bytes(1, MODE_CUSTOM), 0xA7 to typed(4, bytes(1, 0, *watts.toIntArray()))))
    }

    private val PROTOCOLS = listOf("SCP on C1", "UFCS on C1", "SCP on C2", "UFCS on C2")
    private val LIMITS = PowerLimits(
        limits = listOf(
            Limit("C1 out", 140, 20, 140),
            Limit("C1 in", 140, 20, 140, input = true),
            Limit("C2 out", 140, 20, 140),
            Limit("C2 in", 110, 20, 140, input = true),
            // The USB-A port accepts 18 W or 22 W and cannot be turned off.
            Limit("A out", 18, 18, 22, step = 4, canBeOff = false),
        ),
        totalOut = 300,
        totalIn = 250,
        presets = listOf(
            "Full power" to listOf(140, 140, 140, 110, 18),
            "Cool" to listOf(45, 45, 45, 45, 18),
        ),
    )
}

/** A timer runs for up to 23 hours and 59 minutes. */
const val MAX_TIMER = 86_340

/** Names the USB devices of three ports from their vendor and product IDs. */
private fun usbIds(value: ByteArray?): List<String?> {
    // The value can arrive without its type byte.
    val ids = when (value?.size) {
        13 -> value.copyOfRange(1, 13)
        12 -> value
        else -> return emptyList()
    }
    return (0 until 3).map { i ->
        val vendor = ids.u16le(i * 4)
        val product = ids.u16le(i * 4 + 2)
        when {
            // Zero and the values from FFFA mean that the device sent no ID.
            vendor == 0 || vendor >= 0xFFFA -> null
            else -> USB_PRODUCTS[vendor to product] ?: USB_VENDORS[vendor]?.let { "$it device" }
                ?: "USB %04X:%04X".format(vendor, product)
        }
    }
}

private val USB_VENDORS = mapOf(
    0x05AC to "Apple", 0x04E8 to "Samsung", 0x2717 to "Xiaomi", 0x12D1 to "Huawei", 0x18D1 to "Google",
    0x1004 to "LG", 0x291A to "Anker", 0x03F0 to "HP", 0x413C to "Dell", 0x17EF to "Lenovo",
    0x045E to "Microsoft", 0x0B05 to "ASUS", 0x0DB0 to "MSI", 0x1532 to "Razer",
)
private val USB_PRODUCTS = mapOf(
    (0x05AC to 0x7519) to "iPhone 17", (0x05AC to 0x7319) to "MacBook Pro", (0x05AC to 0x7117) to "iPad Pro",
    (0x291A to 0x110A) to "Prime Power Bank 26K", (0x291A to 0x110B) to "Prime Power Bank 20K",
)
