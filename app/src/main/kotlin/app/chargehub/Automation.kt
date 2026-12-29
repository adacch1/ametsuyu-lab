package app.chargehub

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime

/** Turns a port off after its device stops drawing power. */
data class AutoOff(val address: String, val port: Int, val belowWatts: Double = 2.0, val afterSeconds: Int = 120)

/**
 * Stops a charge at a battery level.
 *
 * @property battery 0 is the battery of the device itself. 1 and 2 are the devices on the two outputs of the cable.
 * @property target the device and the port to turn off. Null stops the input of the power bank itself, or only alerts for a cable.
 */
data class ChargeLimit(val address: String, val battery: Int, val percent: Int, val target: Pair<String, Int>? = null)

/**
 * Switches ports at a time of day. A null [address] means all devices, and a null [port] means all ports. An owner can pause it
 * with [enabled]. [since] is the minute of the last change, see [changed].
 */
data class Schedule(
    val id: Int, val address: String?, val port: Int?, val minute: Int, val days: Set<Int>, val on: Boolean,
    val enabled: Boolean = true, val since: Long = 0,
)

private const val DAY = 24 * 60L

/** Counts the minutes from 1970 on the clock of the phone. */
private fun LocalDateTime.minutes() = toLocalDate().toEpochDay() * DAY + hour * 60 + minute

/** Call this when somebody adds, changes, or switches on a schedule. It then waits for its next time, and does not catch up on one that has passed. */
fun Schedule.changed(now: LocalDateTime = LocalDateTime.now()) = copy(since = now.minutes())

/** Dims every screen from [from] to [to], in minutes of the day. */
data class Night(val enabled: Boolean = false, val from: Int = 23 * 60, val to: Int = 7 * 60) {
    fun contains(minute: Int) = if (from <= to) minute in from until to else minute >= from || minute < to
}

data class Rules(
    val autoOff: List<AutoOff> = emptyList(),
    val chargeLimits: List<ChargeLimit> = emptyList(),
    val schedules: List<Schedule> = emptyList(),
    val night: Night = Night(),
) {
    /** Drops every rule that names a removed device. */
    fun without(address: String) = copy(
        autoOff = autoOff.filter { it.address != address },
        chargeLimits = chargeLimits.filter { it.address != address && it.target?.first != address },
        schedules = schedules.filter { it.address != address },
    )

    fun toJson(): String = JSONObject()
        .put("autoOff", JSONArray(autoOff.map { JSONObject().put("a", it.address).put("p", it.port).put("w", it.belowWatts).put("s", it.afterSeconds) }))
        .put(
            "limits",
            JSONArray(
                chargeLimits.map {
                    JSONObject().put("a", it.address).put("b", it.battery).put("n", it.percent)
                        .put("ta", it.target?.first).put("tp", it.target?.second)
                },
            ),
        )
        .put(
            "schedules",
            JSONArray(
                schedules.map {
                    JSONObject().put("i", it.id).put("a", it.address).put("p", it.port).put("m", it.minute)
                        .put("d", JSONArray(it.days.sorted())).put("on", it.on).put("e", it.enabled).put("c", it.since)
                },
            ),
        )
        .put("night", JSONObject().put("on", night.enabled).put("from", night.from).put("to", night.to))
        .toString()

    companion object {
        fun fromJson(text: String): Rules {
            val o = JSONObject(text)
            fun items(name: String) = o.optJSONArray(name)?.let { a -> List(a.length()) { a.getJSONObject(it) } }.orEmpty()
            fun JSONObject.int(name: String) = if (isNull(name)) null else getInt(name)
            fun JSONObject.text(name: String) = if (isNull(name)) null else getString(name)
            return Rules(
                items("autoOff").map { AutoOff(it.getString("a"), it.getInt("p"), it.getDouble("w"), it.getInt("s")) },
                items("limits").map {
                    val target = it.text("ta")?.let { address -> address to it.getInt("tp") }
                    ChargeLimit(it.getString("a"), it.getInt("b"), it.getInt("n"), target)
                },
                items("schedules").map {
                    val days = it.getJSONArray("d")
                    Schedule(it.getInt("i"), it.text("a"), it.int("p"), it.getInt("m"), List(days.length(), days::getInt).toSet(), it.getBoolean("on"), it.optBoolean("e", true), it.optLong("c"))
                },
                o.optJSONObject("night")?.let { Night(it.getBoolean("on"), it.getInt("from"), it.getInt("to")) } ?: Night(),
            )
        }
    }
}

/** Something that happens by itself [at] a time. Without a [schedule], it is the night, which [dims] the screens or ends. */
class Next(val at: LocalDateTime, val schedule: Schedule? = null, val dims: Boolean = false)

/** What happens next after [now]. A rule for a full battery has no time. */
fun Rules.next(now: LocalDateTime): Next? {
    val days = (0L..7).map { now.toLocalDate().plusDays(it) }
    fun List<LocalDate>.at(minute: Int) = map { it.atTime(minute / 60, minute % 60) }
    val plans = schedules.filter { it.enabled }.flatMap { s -> days.filter { it.dayOfWeek.value in s.days }.at(s.minute).map { Next(it, s) } }
    val nights = if (night.enabled && night.from != night.to) days.at(night.from).map { Next(it, dims = true) } + days.at(night.to).map { Next(it) } else emptyList()
    return (plans + nights).filter { it.at > now }.minByOrNull { it.at }
}

/** Something that the automation asks the hub to do. */
sealed interface Action {
    /**
     * Sets a control, such as `port0`, on one device. After the device confirms the change, the hub passes [rule]
     * to [Automation.confirmed] and shows [alert]. Without that call, the automation tries again.
     */
    data class Set(
        val address: String,
        val control: String,
        val value: Int,
        val why: String,
        val rule: Any? = null,
        val alert: Alert? = null,
    ) : Action

    /** Switches all ports of one device, or of every device when [address] is null. [rule] works as in [Set]. */
    data class SwitchAll(val address: String?, val on: Boolean, val rule: Any? = null) : Action
    data class NightMode(val on: Boolean) : Action
    data class Alert(val title: String, val text: String) : Action
}

/** A stopped power bank charges again after it falls this far below its limit. */
const val RESUME_GAP = 5

/**
 * Decides what to do from the readings and the time. It does no work itself.
 *
 * @param stopped the value of [Automation.stopped] when the app ended.
 * @param dimmed whether the screens were dim when the app ended.
 */
class Automation(stopped: Set<String> = emptySet(), private val dimmed: Boolean = false) {
    private class Watch(var armed: Boolean = false, var lowSince: Long? = null)

    /** A command that waits for the device to confirm it. [at] is the time of the next attempt. */
    private class Pending(val command: Action.Set, var at: Long)

    private val watches = HashMap<AutoOff, Watch>()
    private val pending = HashMap<String, Pending>()

    /** The minute of the last attempt, and the day of the last success. Both count from 1970. */
    private val tried = HashMap<Schedule, Long>()
    private val done = HashMap<Schedule, Long>()
    private var wasNight: Boolean? = null
    private val hot = HashSet<String>()
    private val faults = HashMap<String, String>()

    /**
     * The batteries that reached their limit, as the address and the number of the battery.
     *
     * The hub stores them, because a power bank stays stopped when the app ends, and only this list tells who
     * stopped it. A power bank leaves the list after it confirms that it charges again, and not before.
     */
    val stopped = HashSet(stopped)

    /** Handles one reading of [device]. [now] is in milliseconds of a clock that never goes back. */
    fun onReading(device: DeviceUi, rules: Rules, now: Long): List<Action> {
        val actions = mutableListOf<Action>()
        watches.keys.retainAll(rules.autoOff.toSet())
        for (rule in rules.autoOff) {
            if (rule.address != device.address) continue
            val port = device.ports.getOrNull(rule.port) ?: continue
            val watch = watches.getOrPut(rule, ::Watch)
            when {
                // Start to watch after a real charge begins, so an empty port does not trigger the rule.
                port.watts >= ARM_WATTS -> {
                    watch.armed = true
                    watch.lowSince = null
                }
                !watch.armed || port.watts >= rule.belowWatts -> watch.lowSince = null
                watch.lowSince == null -> watch.lowSince = now
                now - watch.lowSince!! >= rule.afterSeconds * 1000L -> {
                    // The next attempt has to wait as long as the first one.
                    watch.lowSince = now
                    val alert = Action.Alert("Charge finished", "${device.name} turned off ${port.label}, because its device is full.")
                    actions += Action.Set(device.address, "port${rule.port}", 0, "the device is full", rule, alert)
                }
            }
        }

        for (battery in 0..2) checkLimit(device, battery, rules, now, actions)

        val celsius = device.celsius
        if (celsius != null && celsius >= HOT_CELSIUS && hot.add(device.address)) {
            actions += Action.Alert("${device.name} is hot", "It reports $celsius °C. Move it to a cooler place.")
        } else if (celsius != null && celsius < HOT_CELSIUS - 5) {
            hot.remove(device.address)
        }
        val fault = device.fault
        if (fault != null && faults.put(device.address, fault) != fault) {
            actions += Action.Alert(device.name, fault)
        } else if (fault == null) {
            faults.remove(device.address)
        }
        return actions
    }

    private fun checkLimit(device: DeviceUi, battery: Int, rules: Rules, now: Long, actions: MutableList<Action>) {
        val key = "${device.address}/$battery"
        val percent = device.batteryPercent(battery) ?: return
        val limit = rules.chargeLimits.find { it.address == device.address && it.battery == battery }
        val target = limit?.target
        val over = limit != null && percent >= limit.percent
        val under = limit == null || percent <= limit.percent - (if (battery == 0) RESUME_GAP else PHONE_GAP)
        val resumes = pending[key]?.command?.value == 1
        if (over && resumes) {
            // It charges again, although it never confirmed that.
            stopped.remove(key)
            pending.remove(key)
        }
        if (over && stopped.add(key)) {
            val why = "the battery reached $percent %"
            val stop = when {
                target != null -> Action.Set(target.first, "port${target.second}", 0, why, key)
                battery == 0 -> Action.Set(device.address, "charge", 0, why, key)
                else -> null
            }
            if (stop != null) pending[key] = Pending(stop, now)
            actions += Action.Alert("Battery at $percent %", "${device.name} reached the limit of ${limit!!.percent} %.")
        } else if (under && key in stopped) {
            if (battery == 0 && target == null) {
                val why = if (limit == null) "its limit is gone" else "the battery fell to $percent %"
                if (!resumes) pending[key] = Pending(Action.Set(device.address, "charge", 1, why, key), now)
            } else {
                stopped.remove(key)
                pending.remove(key)
            }
        }
        pending[key]?.let {
            if (now >= it.at) {
                it.at = now + RETRY_MS
                actions += it.command
            }
        }
    }

    /** Call this when the cable at [address] connects. A phone that stopped its own power supply can be another one now. */
    fun cableConnected(address: String, rules: Rules) {
        for (limit in rules.chargeLimits) {
            if (limit.address != address || limit.target == null) continue
            stopped.remove("$address/${limit.battery}")
            pending.remove("$address/${limit.battery}")
        }
    }

    /** Handles the time of day. Call it at least once a minute. */
    fun onTime(rules: Rules, now: LocalDateTime): List<Action> {
        val actions = mutableListOf<Action>()
        val minute = now.hour * 60 + now.minute
        val today = now.toLocalDate().toEpochDay()
        for (s in rules.schedules) {
            // The phone can sleep through the exact minute, and a device can be away. So a schedule stays due for a while.
            if (!s.enabled || now.dayOfWeek.value !in s.days || minute - s.minute !in 0 until LATE_MINUTES || done[s] == today) continue
            if (today * DAY + s.minute < s.since) continue
            val attempt = now.minutes()
            if (tried.put(s, attempt) == attempt) continue
            actions += if (s.address != null && s.port != null) {
                Action.Set(s.address, "port${s.port}", if (s.on) 1 else 0, "of its schedule", s)
            } else {
                Action.SwitchAll(s.address, s.on, s)
            }
        }
        val night = rules.night.enabled && rules.night.contains(minute)
        // The first call after a start compares with the state from before it. The night can end while the app is closed.
        if (night != (wasNight ?: (dimmed && rules.night.enabled))) actions += Action.NightMode(night)
        wasNight = night
        return actions
    }

    /** Ends the attempts of [rule], because every device confirmed its command. */
    fun confirmed(rule: Any?) {
        when (rule) {
            is AutoOff -> watches.remove(rule)
            is Schedule -> done[rule] = (tried[rule] ?: return) / DAY
            is String -> if (pending.remove(rule)?.command?.value == 1) stopped.remove(rule)
        }
    }

    private companion object {
        const val ARM_WATTS = 5.0
        const val RETRY_MS = 60_000L

        /** A phone that keeps its battery at the limit moves up and down by 1 %. */
        const val PHONE_GAP = 2
        const val HOT_CELSIUS = 50
        const val LATE_MINUTES = 10
    }
}

/** Reads the level of battery 0 (the device), or 1 or 2 (the devices on the cable outputs). */
fun DeviceUi.batteryPercent(battery: Int): Int? =
    if (battery == 0) this.battery?.percent else ports.getOrNull(battery - 1)?.batteryPercent
