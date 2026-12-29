package app.chargehub

import java.io.IOException

enum class Kind { ANKER, XIAOMI }

/** A product that the app can decode and control. [short] is a name that fits into a widget. */
enum class Model(
    val title: String, val short: String, val number: String, val kind: Kind,
    /** The watts that all ports together can deliver. */
    val rated: Int? = null,
) {
    CHARGER_160("Anker Prime Charger 160W", "Anker charger", "A2687", Kind.ANKER, 160),
    BANK_26K("Anker Prime Power Bank 26K", "Power bank", "A110A", Kind.ANKER),
    // At a mains voltage of 200 V to 240 V. Below that, it delivers 110 W.
    CUK_BRICK("CUKTECH 10 GaN Charger Ultra", "CUKTECH charger", "AD1204U", Kind.XIAOMI, 120),
    CUK_CABLE("CUKTECH 10 Ultra cable", "CUKTECH cable", "C2C615U", Kind.XIAOMI),
}

/** One row of readings. [output] is false for a row that the total must not count, such as an input. */
data class Port(
    val label: String,
    val volts: Double,
    val amps: Double,
    val watts: Double,
    val note: String = "",
    val output: Boolean = true,
    /** Whether the port can deliver power, or null when the device does not report it. */
    val on: Boolean? = null,
    /** Seconds until the device turns the port off, or null without a running timer. */
    val timerSeconds: Int? = null,
    val cable: String? = null,
    val device: String? = null,
    val protocol: String? = null,
    /** The battery level that the connected device reports, or null. */
    val batteryPercent: Int? = null,
) {
    /** Whether the power flows into the battery of the device. The input of a cable only measures it. */
    val charges get() = !output && label != INPUT
}

/** Battery readings of a power bank. Each value is null until the device reports it. */
data class Battery(
    val percent: Int,
    val health: Int? = null,
    val cycles: Int? = null,
    val minutesLeft: Int? = null,
    val inWatts: Double? = null,
    val outWatts: Double? = null,
)

/** A setting that a device reports and accepts. A null value means that the device has not reported it. */
sealed interface Control {
    val id: String
    val title: String
    val help: String?

    data class Toggle(
        override val id: String,
        override val title: String,
        val on: Boolean?,
        override val help: String? = null,
        /** The name of the port that this switch belongs to, and the title without this port. */
        val port: String? = null,
        val short: String = title,
    ) : Control

    data class Choice(
        override val id: String,
        override val title: String,
        val options: List<Pair<Int, String>>,
        val value: Int?,
        override val help: String? = null,
    ) : Control

    data class Level(
        override val id: String,
        override val title: String,
        val value: Int?,
        val range: IntRange,
        val step: Int,
        val unit: String,
        override val help: String? = null,
    ) : Control
}

data class ControlGroup(val title: String, val controls: List<Control>)

/** The watt limit of one port. */
data class Limit(
    val label: String,
    val watts: Int,
    val min: Int,
    val max: Int,
    val step: Int = 5,
    /** Whether 0 W is allowed. It turns the port off. */
    val canBeOff: Boolean = true,
    /** True for power that flows into the device. */
    val input: Boolean = false,
)

/** The watt limits that a device accepts as one set. */
data class PowerLimits(
    val limits: List<Limit>,
    val totalOut: Int,
    val totalIn: Int? = null,
    val presets: List<Pair<String, List<Int>>> = emptyList(),
) {
    fun with(watts: List<Int>) = copy(limits = limits.zip(watts) { limit, w -> limit.copy(watts = w) })

    /** Returns why a device would refuse these limits, or null when they are valid. */
    fun problem(): String? {
        for (l in limits) {
            if (l.watts == 0 && l.canBeOff) continue
            if (l.watts !in l.min..l.max) {
                val off = if (l.canBeOff) "0 W, or " else ""
                return "${l.label} accepts $off${l.min} W to ${l.max} W."
            }
        }
        val out = limits.filter { !it.input }.sumOf { it.watts }
        if (out > totalOut) return "The outputs add up to $out W. The device allows $totalOut W."
        val into = limits.filter { it.input }.sumOf { it.watts }
        if (totalIn != null && into > totalIn) return "The inputs add up to $into W. The device allows $totalIn W."
        return null
    }
}

/** What a device shows at one moment. */
class DeviceView(
    val ports: List<Port>,
    val groups: List<ControlGroup> = emptyList(),
    val limits: PowerLimits? = null,
    val battery: Battery? = null,
    val celsius: Int? = null,
)

/** Commands for a connected device. Each call returns after the device confirms the change, and throws when it does not. */
interface DeviceSession {
    /**
     * Sets one control. Port switches use the IDs `port0`, `port1`, and so on. Port timers use `timer0`,
     * `timer1`, and so on, with the time in seconds.
     */
    suspend fun set(id: String, value: Int)

    suspend fun setLimits(watts: List<Int>): Unit = throw IOException("This device has no power limits")

    suspend fun sendPicture(jpeg: ByteArray, onProgress: (Float) -> Unit): Unit =
        throw IOException("This device does not take pictures")
}

enum class Link { WAITING, NEEDS_TOKEN, CONNECTING, SIGNING_IN, LIVE, FAILED }

/** One saved device, as the screens show it. */
data class DeviceUi(
    val address: String,
    val name: String,
    val kind: Kind,
    val model: Model? = null,
    val link: Link = Link.WAITING,
    /** Why the connection failed, or what the owner has to do. */
    val message: String? = null,
    val ports: List<Port> = emptyList(),
    val battery: Battery? = null,
    val celsius: Int? = null,
    val groups: List<ControlGroup> = emptyList(),
    val limits: PowerLimits? = null,
    val firmware: String? = null,
    val serial: String? = null,
    val fault: String? = null,
    /** The control that waits for an answer from the device. */
    val busy: String? = null,
) {
    val live get() = link == Link.LIVE

    /** The power that the device delivers. */
    val watts get() = ports.filter { it.output }.sumOf { it.watts }

    /** Whether power flows into the battery. */
    val charging get() = (battery?.inWatts ?: 0.0) > 0.5

    /** The power next to a battery level: the input while the battery charges, and the output otherwise. */
    val flow get() = if (charging) battery?.inWatts ?: 0.0 else watts

    /** The main number of the device. */
    val value get() = battery?.let { "${it.percent} %" } ?: watts(watts)

    /** The name of the active charging mode, or null when the device does not report it. */
    val mode: String? get() = ((control("mode") ?: control("scene")) as? Control.Choice)?.let { m -> m.options.find { it.first == m.value }?.second }

    fun control(id: String) = groups.flatMap { it.controls }.find { it.id == id }
}

/**
 * The live devices whose power counts. The CUKTECH cable passes on the power of a charger, so a sum with both would count it
 * twice. The cable counts only while no other device delivers as much. Then a charger feeds it that the app does not know.
 */
fun List<DeviceUi>.sources(): List<DeviceUi> {
    val (cables, others) = filter { it.live }.partition { it.model == Model.CUK_CABLE }
    return others + cables.filter { !fed(it.watts, others.map(DeviceUi::watts)) }
}

/** Whether one of the [others] can be the source of the [watts] that a cable passes on. The two meters differ a little. */
fun fed(watts: Double, others: List<Double>) = others.any { it >= watts * 0.9 }

/** The power that all live devices deliver together. */
fun List<DeviceUi>.delivered() = sources().sumOf { it.watts }
