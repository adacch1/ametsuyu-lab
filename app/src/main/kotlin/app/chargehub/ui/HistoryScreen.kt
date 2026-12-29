@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.chargehub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.chargehub.DeviceUi
import app.chargehub.Hub
import app.chargehub.Period
import app.chargehub.R
import app.chargehub.Slice
import app.chargehub.Span
import app.chargehub.byPort
import app.chargehub.cost
import app.chargehub.energy
import app.chargehub.glued
import app.chargehub.historyCsv
import app.chargehub.passes
import app.chargehub.shareLines
import app.chargehub.watts
import app.chargehub.withDays
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.WeekFields
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The energy of a day, a week, or a month. Each earlier period is one page to the left. */
@Composable
fun HistoryScreen(hub: Hub) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val zone = ZoneId.systemDefault()
    val devices by hub.devices.collectAsState()
    val settings by hub.settings.collectAsState()
    val version by hub.history.version.collectAsState()
    var span by rememberSaveable { mutableStateOf(Span.DAY) }
    // The page that the chart starts with after the span changes.
    var start by rememberSaveable { mutableIntStateOf(0) }
    var only by rememberSaveable { mutableStateOf<String?>(null) }
    // The sums of all days, or null until they are here.
    val stored by produceState<List<Slice>?>(null, version) { value = withContext(Dispatchers.IO) { hub.history.days(0, Long.MAX_VALUE) } }
    val days = stored.orEmpty()
    val today = remember(version) { LocalDate.now() }
    fun period(offset: Int, day: LocalDate = today, of: Span = span) = Period(of, offset, day, WeekFields.of(Locale.getDefault()).firstDayOfWeek)
    fun page(day: LocalDate, of: Span = span) = period(0, of = of).since(period(0, day, of)) - 1
    val pages = remember(stored, span, today) { days.firstOrNull()?.let { page(LocalDate.ofEpochDay(it.time)) + 1 } ?: 1 }
    // Until the days are here, every page is possible, so a restored page stays.
    val pager = key(span) { rememberPagerState(start) { if (stored == null) Int.MAX_VALUE else pages } }
    val shown = period(-pager.currentPage)
    fun open(next: Span, day: LocalDate) {
        val page = page(day, next)
        if (next == span) scope.launch { pager.animateScrollToPage(page) }
        start = page
        span = next
    }

    fun name(address: String) = devices.find { it.address == address }?.name ?: "Removed device"
    fun wanted(s: Slice) = only == null || s.address == only
    fun counts(s: Slice) = !s.input && wanted(s) && (only != null || !s.passes)
    fun price(wh: Double) = cost(wh, settings.price, settings.currency)?.replace(' ', '\u00A0')
    val total = days.filter { it in shown && counts(it) }.sumOf { it.wattHours }
    val empty = stored?.isEmpty() == true

    GlowPage(
        title = "${only?.let(::name) ?: shown.title}, ${energy(total)}",
        label = if (empty) "History" else shown.title,
        glows = total > 0 || stored == null,
        scroll = scroll,
        actions = {
            fun turn(by: Int) = scope.launch { pager.animateScrollToPage(pager.targetPage + by) }
            if (pages > 1) {
                SymbolButton(R.drawable.ic_chevron_left, "Earlier", { turn(1) }, enabled = pager.currentPage < pages - 1)
                SymbolButton(R.drawable.ic_chevron_right, "Later", { turn(-1) }, enabled = pager.currentPage > 0)
            }
            if (!empty) {
                SymbolButton(R.drawable.ic_share, "Share this period as CSV", {
                    scope.launch(Dispatchers.IO) {
                        val (from, to) = shown.minutes(zone)
                        val names = devices.associate { it.address to it.name }
                        context.shareLines("ametsuyu-lab-${shown.first}.csv", historyCsv(hub.history.minutes(from, to).filter(::wanted).withDays(days.filter { it in shown && wanted(it) }, zone)) { names[it] ?: it })
                    }
                }, enabled = total > 0)
            }
        },
        header = {
            if (empty) return@GlowPage Text(
                "No energy yet", Modifier.padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 60.dp), Glow.ink, style = MaterialTheme.typography.displaySmall,
            )
            Total(total, ready = stored != null)
            key(span) { HorizontalPager(pager, Modifier.fillMaxWidth().padding(bottom = 40.dp).height(if (largeText) 320.dp else if (lying) 172.dp else 240.dp), reverseLayout = true, key = { it }) { page ->
                val here = period(-page)
                val minutes by produceState<List<Slice>?>(null, page, version) {
                    val (from, to) = here.minutes(zone)
                    if (span == Span.DAY) value = withContext(Dispatchers.IO) { hub.history.minutes(from, to) }
                }
                // The sum of a day stays after its hours are gone.
                val kept = days.filter { it in here && counts(it) }
                val sum = kept.sumOf { it.wattHours }
                val kilo = sum >= 1000
                val sums = here.sum(if (span == Span.DAY) minutes.orEmpty().filter(::counts) else kept, zone)
                val source = @Composable { Source("Delivered by ${only?.let(::name) ?: "all devices"}", if (kept.isEmpty()) null else price(sum)) }
                if (kept.isNotEmpty() && minutes != null && sums.all { it == 0.0 }) Box(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                    source()
                    Text(
                        "Ametsuyu Lab keeps the hours of a day for five weeks.", Modifier.align(Alignment.Center).padding(horizontal = 20.dp), Glow.ink,
                        textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge,
                    )
                } else ColumnChart(
                    if (kilo) sums.map { it / 1000 } else sums, if (kilo) "kWh" else "Wh", here::label,
                    { (if (sums[it] > 0) listOfNotNull(amount(sums[it], kilo), price(sums[it])).joinToString("  ") else "No energy") to here.name(it) },
                    Modifier.fillMaxSize().padding(horizontal = 20.dp), if (span == Span.DAY) null else ({ open(Span.DAY, here.first.plusDays(it.toLong())) }), source,
                )
            } }
        },
    ) {
        if (empty) return@GlowPage Text(
            "Ametsuyu Lab adds up the energy of every port while a device is connected. The first minute appears here soon.",
            Modifier.padding(horizontal = 4.dp, vertical = 8.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
        )
        ConnectedChoice(Span.entries.map { it.ordinal to it.label }, span.ordinal, Modifier.fillMaxWidth(), container = boxColor) {
            val next = Span.entries[it]
            // The place in time stays. A second tap on the same span returns to today.
            open(next, if (next == span || today in shown.first..shown.last) today else shown.last)
        }
        DevicePicker(devices, only, only?.let(::name) ?: "All devices") { only = it }
        val (counted, passed) = days.filter { it in shown && !it.input && wanted(it) }.byPort().partition(::counts)
        if (stored != null && counted.isEmpty() && passed.isEmpty()) Text(
            "No energy in this period.", Modifier.padding(horizontal = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
        )
        fun liquid(port: Slice) = devices.find { it.address == port.address }?.model.liquid(port.port)
        // One card for each device, or for each port of the device that is selected.
        val cards = (counted + passed).groupBy { if (only == null) it.address else it.port }.values.map { ports -> ports.sortedBy { PORTS.indexOf(it.port) } }.sortedByDescending { ports -> ports.sumOf { it.wattHours } }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (ports in cards) key(ports[0].address, if (only == null) null else ports[0].port) {
                val sum = ports.sumOf { it.wattHours }
                EnergyCard(
                    devices.find { it.address == ports[0].address }, if (only == null) name(ports[0].address) else ports[0].port,
                    // The energy that a cable passes on belongs to a charger already. The legend takes the place of a note for the ports of a device.
                    if (ports[0] in passed) "Passes on the power of a charger" else if (only != null) "Peak ${watts(ports[0].peak)}" else null, amount(sum, total >= 1000), price(sum),
                    if (ports[0] in passed) emptyList() else ports.map { Triple(tint(liquid(it)).mark, it, if (ports.size > 1) amount(it.wattHours, total >= 1000) else "") }, sum / cards[0].sumOf { it.wattHours },
                    onClick = if (only == null) ({ only = ports[0].address }) else null,
                )
            }
        }
        val best = days.filter(::counts).groupBy { it.time }.mapValues { (_, s) -> s.sumOf { it.wattHours } }.maxByOrNull { it.value }
        val peak = days.filter(::counts).maxByOrNull { it.peak }
        if (best != null && peak != null) {
            fun day(time: Long) = Period(Span.DAY, (time - today.toEpochDay()).toInt(), today).title
            fun show(time: Long) {
                open(Span.DAY, LocalDate.ofEpochDay(time))
                scope.launch { scroll.animateScrollTo(0) }
            }
            val ink = MaterialTheme.colorScheme.onSurface
            SectionTitle("Records")
            Rows {
                InfoRow("Most energy in one day", 0, 2, day(best.key), trailing = { Reading(amount(best.value, total >= 1000), 24.sp, color = ink) }) { show(best.key) }
                InfoRow(
                    "Highest power of one port", 1, 2, "${peak.port} of ${name(peak.address)}, ${day(peak.time)}",
                    trailing = { Reading(watts(peak.peak), 24.sp, color = ink) },
                ) { show(peak.time) }
            }
        }
    }
}

/** Formats the energy in the unit of its page, so the numbers compare at a glance. A value that is too small for [kilo] keeps its own unit. */
private fun amount(wattHours: Double, kilo: Boolean) = if (kilo && wattHours >= 5) "%.2f kWh".format(wattHours / 1000) else energy(wattHours)

/** The main number. It appears together with the first columns. */
@Composable
private fun Total(wattHours: Double, ready: Boolean) = Reading(energy(wattHours), 96.sp, Modifier.padding(horizontal = 18.dp).alpha(if (ready) 1f else 0f), fit = true)

/** Says where the main number comes from, and what it costs. */
@Composable
private fun Source(from: String, cost: String?) {
    val style = MaterialTheme.typography.titleMedium
    val text = @Composable { modifier: Modifier -> Text(from, modifier, Glow.ink, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    val end = @Composable { if (cost != null) Text(cost, color = Glow.ink, style = style.tabular, maxLines = 1) }
    if (largeText) Column { text(Modifier); end() }
    else Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { text(Modifier.weight(1f)); end() }
}

/** The title of the list by port. It opens a menu that filters the page for one device. */
@Composable
private fun DevicePicker(devices: List<DeviceUi>, selected: String?, label: String, onSelect: (String?) -> Unit) = Box(Modifier.padding(top = 12.dp)) {
    var open by remember { mutableStateOf(false) }
    fun entry(name: String, address: String?, picture: @Composable () -> Unit) =
        Entry(name, address == selected, { Box(Modifier.size(32.dp, 40.dp), Alignment.Center) { picture() } }) { onSelect(address) }
    TextButton(
        { open = true }, ButtonDefaults.shapes(), colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
        contentPadding = PaddingValues(start = 16.dp, end = 12.dp),
    ) {
        Text(label, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMediumEmphasized)
        Symbol(R.drawable.ic_keyboard_arrow_down, "Select a device")
    }
    Menu(open, { open = false }, listOf(entry("All devices", null) { Symbol(R.drawable.ic_bolt, null) }) + devices.map { d -> entry(d.name, d.address) { ProductPhoto(d.model, Modifier.fillMaxSize()) } })
}

private val PORTS = listOf("C1", "C2", "C3", "A")

/**
 * The energy of a device, or of one of its ports. The tube holds the [liquids] of the ports with their energy, and [part] of it is full, which
 * compares the cards. Without a [note], a legend names the ports.
 */
@Composable
private fun EnergyCard(device: DeviceUi?, title: String, note: String?, energy: String, cost: String?, liquids: List<Triple<Color, Slice, String>>, part: Double, onClick: (() -> Unit)?) {
    val (ink, quiet) = MaterialTheme.colorScheme.run { onSurface to onSurfaceVariant }
    val amount = @Composable {
        Reading(energy, 28.sp, color = ink)
        if (cost != null) Text(cost, color = quiet, style = MaterialTheme.typography.bodyMedium.tabular, maxLines = 1)
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(TILE)).background(boxColor).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier.semantics(mergeDescendants = true) {})
            .padding(start = 16.dp, end = 20.dp, top = 14.dp, bottom = 18.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp, 64.dp), Alignment.Center) {
            if (device?.model == null) Badge(R.drawable.ic_electrical_services)
            // The screen in the photo shows readings only while there are some.
            else ProductPhoto(device.model, Modifier.fillMaxSize(), device = device.takeIf { it.live })
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, color = ink, style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (note != null) Text(note.glued(), color = quiet, style = MaterialTheme.typography.bodyMedium)
                    if (largeText) amount()
                }
                if (!largeText) Column(horizontalAlignment = Alignment.End) { amount() }
            }
            if (liquids.isNotEmpty()) Tube(liquids.map { (color, port) -> color to port.wattHours }, Modifier.padding(top = if (note == null) 8.dp else 12.dp, bottom = if (note == null) 8.dp else 0.dp), glide(part).toFloat())
            if (note == null) Legend(liquids.map { (color, port, energy) -> Triple(color, port.port, energy) })
        }
    }
}
