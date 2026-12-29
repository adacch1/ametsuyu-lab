package app.chargehub

import android.app.PendingIntent
import android.content.Context
import android.graphics.RectF
import android.graphics.drawable.Icon
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.lerp
import app.chargehub.WidgetPainter.Companion.CAP
import app.chargehub.WidgetPainter.Companion.GAP
import app.chargehub.WidgetPainter.Companion.WIDEST
import app.chargehub.ui.Art
import app.chargehub.ui.Exit
import app.chargehub.ui.Tint
import app.chargehub.ui.flowing
import app.chargehub.ui.flows
import app.chargehub.ui.level
import app.chargehub.ui.liquid
import app.chargehub.ui.load
import app.chargehub.ui.ofMaxAmps
import app.chargehub.ui.status
import kotlin.math.roundToInt

/** Draws the widgets from one state of the [devices]. [live] gives the readings of the device at an address. */
class WidgetViews(private val context: Context, private val devices: List<DeviceUi>, private val live: (String) -> List<LivePoint>) {
    private val now = System.currentTimeMillis()

    /** Draws a widget in the colors of both themes. */
    private fun both(size: SizeF, sizes: Int, paint: WidgetPainter.() -> Unit) = listOf(false, true).map { dark -> WidgetPainter(context, size, sizes, dark).apply(paint) }

    // ---- One device

    /** The widget for one device. Without a [device], a tap goes to [choose]. The launcher gets one widget for each of its [sizes]. */
    fun one(device: DeviceUi?, size: SizeF, choose: PendingIntent, sizes: Int = 1): RemoteViews {
        val (day, night) = both(size, sizes) { one(device) }
        return WidgetPainter.views(day, night, describe(device, ports = true), if (device == null) choose else HubService.open(context, device.address))
    }

    private fun WidgetPainter.one(device: DeviceUi?) {
        val on = device?.takeIf { it.live }
        val power = on != null && on.ports.any { it.flows }
        val wide = width >= maxOf(250f, 12.5f * em)
        val tall = height >= 5f * em + 70
        // Tiles need less room under the text than a large product.
        val high = height >= maxOf(140f, 3.4f * em + 92)
        val art = art(device, open = true)
        when {
            power && high && width >= maxOf(300f, 20 * em) && art != null && on.ports.any { it.flows && it.label in art.sockets } -> wired(on, art)
            power && high && wide -> block(on)
            power && on.fault == null && wide -> row(on, inside())
            else -> alarmed(on?.fault != null) { if (tall && !wide) square(device) else beside(device, inside(), text(device, scale()), tube = true) }
        }
    }

    /** Gives the whole widget the color of a fault, if there is one. */
    private fun WidgetPainter.alarmed(fault: Boolean, content: () -> Unit) {
        if (!fault) return content()
        box(colors.errorContainer, RectF(0f, 0f, width, height), 0f, 0f, 0f, 0f)
        inked(colors.onErrorContainer, content)
    }

    /** What TalkBack says about a device. */
    private fun describe(device: DeviceUi?, ports: Boolean = false) = when {
        device == null -> "Choose a device"
        !device.live -> "${device.name}, ${device.note}"
        else -> listOf(listOfNotNull(device.name, device.value, device.flowing).joinToString(), device.status()).plus(
            if (ports) device.ports.filter { it.flows }.map { listOfNotNull(it.label, it.load, watts(it.watts), voltText(it.volts), ampText(it.amps)).joinToString() } + listOfNotNull(device.quiet) else emptyList(),
        ).joinToString(". ")
    }

    /** How much larger the text of a high widget is. */
    private fun WidgetPainter.scale() = minOf(height / (22 + 5.6f * em), width / (10 * em)).coerceIn(1f, 1.5f)

    private fun WidgetPainter.inside() = (height * 0.15f).coerceIn(6f, 16f).let { RectF(it, it, width - it, height - it) }

    private fun flow(device: DeviceUi) = powerLine(live(device.address), now) { it.flow(device.charging) }

    /** The number of a device, its name, and the time that its battery needs. Without a connection, the reason takes the place of the number. [scale] is 1 for a low widget. */
    private fun text(device: DeviceUi?, scale: Float = 1f) = when {
        device == null -> listOf(Part("Choose a device", 15f * scale, 600, 2, short = "Choose"), Part("Tap to start", 13f * scale, spare = true))
        !device.live -> listOf(Part(device.name, 15f * scale, 600, 2), Part(device.note, 13f * scale, short = device.shortNote))
        device.fault != null -> listOf(Part(device.value, 38f * scale, number = true, spare = true), Part(device.name, 14f * scale, 600, 2), Part(device.fault, 13f * scale, lines = 3, short = "Fault"))
        // Zero watts are no news.
        device.empty -> listOf(Part(device.name, 15f * scale, 600, 2), Part(device.status(), 13f * scale, short = "Idle"))
        else -> listOfNotNull(
            Part(device.value, 38f * scale, number = true, bolt = device.charging),
            Part(device.name, 14f * scale, 600, 2), device.battery?.let { Part(device.status(), 13f * scale, short = device.status().short, spare = true) },
        )
    }

    /** The liquids of a device in a tube, as on the start page. */
    private fun WidgetPainter.tube(device: DeviceUi, box: RectF) = tube(
        if (device.battery != null) listOf(tint(2).mark to 1.0)
        else device.ports.withIndex().filter { it.value.flows }.map { (i, port) -> tint(device.liquid(i)).mark to port.watts },
        box, device.level!!,
    )

    private val DeviceUi.flowsNow get() = live && fault == null && !empty

    /** Whether the device has something for a [tube]. */
    private val DeviceUi.fills get() = flowsNow && level != null

    /** The product, and its [text] next to it. The product leaves when a word needs its room. A [line] fills the room that is left, and a [tube] the foot. */
    private fun WidgetPainter.beside(device: DeviceUi?, box: RectF, text: List<Part>, line: List<Double?>? = null, tube: Boolean = false) {
        val large = (box.height() / 72).coerceIn(1f, 1.6f)
        // All products get the same height, so the widest one decides.
        val high = minOf(box.height(), box.width() * 0.42f / WIDEST)
        val slot = RectF(box.left, box.centerY() - high / 2, box.left + high * WIDEST, box.centerY() + high / 2)
        val room = box.right - slot.right - 14 * large
        // A low widget has room for one line under the number.
        val fits = text.all { it.spare || fits(it, room, if (box.height() < 22 + 2.6f * em) 1 else it.lines) || room > 5 * em && it.lines > 1 }
        val left = if (fits) photo(device, slot).right + 14 * large else box.left + if (height < 64) 6 else 2
        // A name needs its second line more than a tube.
        val foot = if (tube && device?.fills == true && box.height() >= 4.1f * em + 10 && text.all { it.spare || fits(it, box.right - left, 1) }) 9f * large else 0f
        if (foot > 0) tube(device!!, RectF(left, box.bottom - foot, box.right - 2, box.bottom))
        val place = column(RectF(left, box.top, box.right, box.bottom - if (foot > 0) foot + 9 * large else 0f), text.map { if (foot > 0) it.copy(lines = 1) else it })
        if (line != null) trail(line, RectF(place.right + 24, maxOf(box.top, box.centerY() - 24), box.right - 6, minOf(box.bottom, box.centerY() + 24)))
    }

    /** The product over its number, its name, and its tube. A high widget has room for the ports, too. */
    private fun WidgetPainter.square(device: DeviceUi?) {
        val box = inside()
        val on = device?.takeIf { it.flowsNow }
        val count = if (on != null && width - 2 * GAP >= narrow(on)) on.ports.count { it.flows }.coerceAtMost(4) else 0
        val spare = height - GAP - 6.8f * em - 130
        val rows = minOf(count, (spare / (LOW * em + 4)).toInt())
        val tiles = if (count > 0 && rows >= minOf(count, 2)) minOf(spare, rows * 84f) else 0f
        if (tiles > 0) ports(on!!, RectF(GAP, height - GAP - tiles, width - GAP, height - GAP))
        else if (on?.fills == true) tube(on, RectF(box.left, box.bottom - 11, box.right, box.bottom - 1))
        val low = if (tiles > 0) height - GAP - tiles - 14 else box.bottom - if (on?.fills == true) 25 else 0
        // Without tiles for the ports, only this line says how much power flows.
        val flow = on?.flowing?.takeIf { tiles == 0f }?.let { Part("${on.status()}, $it".glued(), 14.5f, lines = 2, short = on.status(), spare = true) }
        val words = column(RectF(box.left, box.top + (low - box.top) * 0.4f, box.right, low), text(device, 1.12f).map { if (it.number) it.copy(size = 50f) else if (it.spare && flow != null) flow else it }, 1f)
        val photo = photo(device, RectF(box.left, box.top, box.left + box.width() * if (on != null) 0.58f else 0.8f, minOf(words.top - 12, box.top + 150)), down = 0f)
        if (on != null) trail(flow(on), RectF(photo.right + 14, photo.centerY() - 17, box.right - 5, photo.centerY() + 17))
    }

    /**
     * The product with a cable from each socket in use to the tile of its port. The number and the name stand under the product
     * if it keeps its size that way, and over the tiles if not.
     */
    private fun WidgetPainter.wired(device: DeviceUi, art: Art) {
        val shape = art.width / art.height
        // Cables that leave at the top or at the bottom need air. It counts every port, so the product keeps its size when you plug in a cable.
        val air = if (art.exit == Exit.RIGHT) 0f else 6 + 9f * device.ports.size.coerceAtMost(4)
        val gap = if (art.exit == Exit.BOTTOM) 42f else 32f
        val high = minOf(height - 24 - air, (width * 0.42f - 13 - gap) / shape)
        val left = maxOf(13 + high * shape + gap, width * 0.34f)
        val under = height - 66 - 3.2f * em - air > 0.85f * high
        val zone = RectF(13f, 12f, left - gap, height - 12)
        val room = RectF(left, GAP + 2, width - GAP - 2, height - GAP - 2)
        var floor = height - GAP
        if (under) {
            val edge = if (device.fault != null) 21f else 16f
            val foot = RectF(edge, height * 0.5f, zone.right + 8, height - edge)
            val name = Part(device.name, 15f, 600, if (line(device.name, sp(15f), 600, foot.width()) != null) 1 else 2)
            val fact = device.fault?.let { Part(it, 14f, lines = 3, short = "Fault") } ?: device.battery?.let { Part(device.status(), 14f, short = device.status().short, spare = true) }
            val text = listOfNotNull(Part(device.value, 46f, number = true, bolt = device.charging), name, fact)
            // The box of a fault lies under the text, so the first round only measures.
            val place = if (device.fault == null) column(foot, text, 1f) else measured { column(foot, text, 1f) }.also { place ->
                box(colors.errorContainer, RectF(GAP, place.top - 13, zone.right + 14, height - GAP), round, round, round, round)
                inked(colors.onErrorContainer) { column(foot, text, 1f) }
            }
            floor = place.top - 6
            zone.bottom = floor - 5
        } else if (device.fault != null) {
            room.top = GAP + maxOf(56f, 4 * em)
            box(colors.errorContainer, RectF(left, GAP, room.right, room.top), round, round, round, round)
            inked(colors.onErrorContainer) { column(RectF(left + 14, GAP + 7, room.right - 14, room.top - 7), listOf(Part(device.name, 14f, 600), Part(device.fault, 12f, lines = 2, short = "Fault"))) }
            room.top += 6
        } else room.top = head(device, RectF(left + 4, 15f, width - 20, height)) + 12
        if (art.exit == Exit.TOP) zone.top += air
        if (art.exit == Exit.BOTTOM) zone.bottom -= air
        cables(art, photo(device, zone, if (under) 0f else 0.5f, if (under) 0f else 0.35f, art), ports(device, room, true), device::liquid, floor)
    }

    /** The name and the number of a device at the top of [box], and next to them its line, or the time that its battery needs. Returns where they end. */
    private fun WidgetPainter.head(device: DeviceUi, box: RectF): Float {
        val stacked = height >= 190
        val name = words(device.name, sp(15f), 600, box.width())
        val number = number(device.value, minOf(sp(44f), height * if (stacked) 0.19f else 0.2f), box.width() * if (stacked) 0.7f else 0.5f, device.charging)
        val base = box.top + number.size * CAP + if (stacked) name.size * CAP + 11 else 0f
        val left = box.left + number.width + 18
        draw(number, box.left, base)
        if (stacked) draw(name, box.left, box.top + name.size * CAP)
        val fact = device.battery?.let { line(device.status(), sp(13f), 400, box.right - left) }
        when {
            !stacked -> column(RectF(left, box.top - 4, box.right, base + 4), listOfNotNull(Part(device.name, 15f, 600, 2), device.battery?.let { Part(device.status(), 13f, spare = true) }))
            fact != null -> draw(fact, left, base)
            device.battery == null -> trail(flow(device), RectF(left, base - number.size * CAP - 3, box.right, base + 3))
        }
        return base
    }

    /** The product with its number and its name, and a tile for each port next to them. Without room for the tiles, a line takes their place. */
    private fun WidgetPainter.row(device: DeviceUi, box: RectF) {
        val photo = minOf(box.height() * WIDEST, 66f)
        val left = box.left + photo + 14 + 6.4f * em + 10
        val room = RectF(left, GAP + 2, width - GAP - 2, height - GAP - 2)
        val count = device.ports.count { it.flows }.coerceAtMost(4)
        val columns = columns(count, room, narrow(device))
        if (columns == null && places(room, narrow(device)) < 2) return beside(device, box, text(device), flow(device))
        // The name gets what the tiles don't need.
        room.left = maxOf(left, room.right - maxOf((columns ?: 1) * 8 * em, width * 0.44f))
        ports(device, room)
        beside(device, RectF(box.left, box.top, room.left - 12, box.bottom), text(device).filter { !it.spare })
    }

    /** The product with its text, and its ports under it. */
    private fun WidgetPainter.block(device: DeviceUi) {
        val box = RectF(GAP + 2, GAP + 2, width - GAP - 2, height - GAP - 2)
        val across = ((box.width() + 4) / (narrow(device) + 4)).toInt().coerceIn(1, 4)
        val cells = ((device.ports.count { it.flows }.coerceAtMost(4) + across - 1) / across) * (LOW * em + 4)
        // The tiles get about half of the height, but the head needs room for a name in two lines.
        val high = if (box.height() < 6.8f * em + 60) maxOf(box.height() * 0.4f, minOf(cells, box.height() - 8 - 3.3f * em)) else box.height() - maxOf(5f * em, box.height() * 0.42f)
        val head = RectF(box.left, box.top, box.right, box.bottom - high - 8)
        val fault = device.fault != null
        if (fault) box(colors.errorContainer, head, round, round, round, round)
        inked(if (fault) colors.onErrorContainer else colors.onSurface) {
            beside(device, RectF(head).apply { inset(8f, 4f) }, text(device, if (height > 260) 1.2f else 1.05f), if (fault) null else flow(device))
        }
        ports(device, RectF(box.left, box.bottom - high, box.right, box.bottom))
    }

    /** The width and the height of each tile when [count] of them stand in [columns]. */
    private fun shape(count: Int, columns: Int, box: RectF): SizeF {
        val rows = (count + columns - 1) / columns
        return SizeF((box.width() - TILE_GAP * (columns - 1)) / columns, (box.height() - TILE_GAP * (rows - 1)) / rows)
    }

    /** The least width of a tile for the ports of [device]: a label, and a small number. */
    private fun WidgetPainter.narrow(device: DeviceUi) =
        32 + number("88.8 W", em, 1000f).width + (device.ports.filter { it.flows }.maxOfOrNull { words(it.label, em, 600, 1000f).width + if (it.charges) 14 else 0 } ?: 0f)

    /** The number of tiles of at least [least] dp that fit into [box]. The size of a box is not exact, so half a dp may be missing. */
    private fun WidgetPainter.places(box: RectF, least: Float) = ((box.width() + TILE_GAP + 0.5f) / (least + TILE_GAP)).toInt() * ((box.height() + TILE_GAP + 0.5f) / (LOW * em + TILE_GAP)).toInt()

    /** The number of columns that gives [count] tiles the best shape, or null if they don't all fit. */
    private fun WidgetPainter.columns(count: Int, box: RectF, least: Float) = (1..count)
        .filter { c -> shape(count, c, box).let { it.width >= least && it.height >= LOW * em - 0.5f } }
        .maxByOrNull { c -> shape(count, c, box).let { minOf(it.width / 2.2f, it.height) } * if (count % c == 0) 1f else 0.8f }

    /** One tile for each port that delivers power. For cables, all of them stand in one [column]. Returns the ports with their places. */
    private fun WidgetPainter.ports(device: DeviceUi, box: RectF, column: Boolean = false): List<Pair<IndexedValue<Port>, RectF>> {
        val points = live(device.address)
        val narrow = narrow(device)
        val fit = places(box, if (column) box.width() else narrow).coerceIn(1, 4)
        // The input of a cable is the sum of its outputs, so it leaves first.
        val active = device.ports.withIndex().filter { it.value.flows }.let { all -> if (all.size > fit) all.filter { it.value.label != INPUT } else all }
        // The strongest ports stay, and the last place says how much the others deliver.
        val shown = if (active.size <= fit) active else active.strongest(maxOf(1, fit - 1)) { (it.value.watts / 10).roundToInt() }
        val rest = (active - shown.toSet()).takeIf { fit > 1 }.orEmpty()
        val count = shown.size + if (rest.isEmpty()) 0 else 1
        val columns = if (column) 1 else columns(count, box, narrow) ?: ((box.width() + TILE_GAP) / (narrow + TILE_GAP)).toInt().coerceIn(1, count)
        val size = shape(count, columns, box)
        fun place(n: Int) = RectF(0f, 0f, size.width, size.height).apply {
            offset(box.left + n % columns * (size.width + TILE_GAP), box.top + n / columns * (size.height + TILE_GAP))
            // The last tile leaves no hole.
            if (n == count - 1) right = box.right
        }
        // Ports next to each other have names of one kind.
        val named = shown.all { (_, port) -> port.device != null && !port.charges && line(port.device, em, 600, size.width - 10.2f * em) != null }
        if (rest.isNotEmpty()) place(count - 1).let { place ->
            box(colors.surfaceBright, place, *FloatArray(4) { minOf(round, place.height() / 2) })
            tile(place)
            val more = words("+${rest.size}", minOf(em, place.height() * 0.6f), 600, place.width() * 0.3f)
            val number = number(watts(rest.filter { it.value.output }.ifEmpty { rest }.sumOf { it.value.watts }), minOf(sp(20f), place.height() * 0.62f), place.width() - more.width - 36)
            draw(number, place.right - 14, place.centerY() + number.size * CAP / 2, 1f)
            draw(more, place.left + 14, place.centerY() + more.size * CAP / 2)
        }
        return shown.mapIndexed { n, port ->
            port to place(n).also { tile(port.value, tint(device.liquid(port.index)), powerLine(points, now) { p -> p.ports.getOrNull(port.index)?.watts ?: 0.0 }, it, named) }
        }
    }

    /** The name of a port, with a bolt if the port charges the battery of the device. Returns where it ends. */
    private fun WidgetPainter.label(port: Port, left: Float, middle: Float, line: Line): Float {
        val x = if (port.charges) left + 14 else left
        if (port.charges) icon(R.drawable.ic_bolt_fill, left - 3, middle - 8, 16f)
        draw(line, x, middle + line.size * CAP / 2)
        return x + line.width
    }

    /**
     * A port, like `MeterTile` in the app: the liquid shows the amps, the pill the volts, and the line the watts. A low tile has one line of text, and
     * a high one shows all steps of the volts. A port that is [named] shows its device in place of its label.
     */
    private fun WidgetPainter.tile(port: Port, tint: Tint, line: List<Double?>, box: RectF, named: Boolean) = inked(tint.ink) {
        meter(box, port.amps.ofMaxAmps, tint, minOf(round, box.height() / 2))
        tile(box)
        val left = box.left + 14
        val name = if (named) port.device!! else port.label
        if (box.height() < 3.7f * em) {
            val high = minOf(box.height() - 9, 1.55f * em)
            val label = words(name, minOf(em, box.height() * 0.6f), 600, box.width() * if (named) 0.6f else 0.4f)
            val size = minOf(sp(20f), box.height() * 0.62f)
            val start = left + label.width + if (port.charges) 24 else 10
            // All numbers count as wide, so the pills of a widget stay or leave together.
            val end = if (start + number("88.8 W", size, 1000f).width + 12 + pillWidth(high) + 7 <= box.right) pill(port.volts, box.right - 7, box.centerY(), high, tint) - 12 else box.right - 14
            val number = number(watts(port.watts), size, end - start)
            draw(number, end, box.centerY() + number.size * CAP / 2, 1f)
            label(port, left, box.centerY(), label)
            return@inked
        }
        val steps = box.height() >= 5.4f * em + 40
        val foot = if (steps) maxOf(22f, sp(13f) * 1.6f) else 0f
        if (steps) steps(port.volts, RectF(left - 4, box.bottom - 12 - foot, box.right - 10, box.bottom - 12), tint)
        val room = box.height() - if (steps) foot + 14 else 0f
        val label = words(name, em, 600, box.width() - 28)
        val number = number(watts(port.watts), minOf(sp(34f), (room - label.size * CAP - 30) / CAP, box.width() * 0.17f + 8), box.width() - 28)
        val top = box.top + (room - label.size * CAP - number.size * CAP - 10) / 2
        val middle = top + label.size * CAP / 2
        val base = top + label.size * CAP + 10 + number.size * CAP
        // With enough height, the pill stands over the line. Otherwise, it takes the place of the line.
        val high = maxOf(22f, sp(13f) * 1.6f)
        val over = middle - high / 2 >= box.top + 8 && base - number.size * CAP > middle + high / 2 + 2
        val edge = when {
            steps -> box.right - 14
            over || left + number("88.8 W", number.size, 1000f).width + 6 <= box.right - 10 - pillWidth(high) -> pill(port.volts, box.right - 10, if (over) middle else box.centerY() + if (port.load != null && !named) 6 else 0, high, tint) - 14
            // A narrow tile has no room for a pill.
            else -> words(voltText(port.volts), em, 400, box.width() / 2).let { draw(it, box.right - 14, middle + it.size * CAP / 2, 1f); box.right - 24 - it.width }
        }
        val x = label(port, left, middle, label) + 6
        // A few letters of a name help nobody.
        if (!named) port.load?.let { words(it, em, 400, (if (steps) box.right - 14 else edge) - x) }?.takeIf { !it.cut }?.let { draw(it, x, top + label.size * CAP) }
        draw(number, left, base)
        trail(line, RectF(left + number.width + 14, base - number.size * CAP - 1, if (steps || over) box.right - 16 else edge, base + 3), 2f, lerp(tint.mark, tint.ink, 0.35f))
    }

    // ---- All devices

    /** The widget for all devices. The launcher gets one widget for each of its [sizes]. */
    fun all(size: SizeF, sizes: Int = 1): RemoteViews {
        var shown = devices
        val (day, night) = both(size, sizes) { shown = all() }
        val text = if (devices.isEmpty()) "Add a device" else "All devices, " + if (devices.any { it.live }) "${watts(devices.delivered())}, ${note(shown)}" else "not connected"
        val faults = devices.filter { it.live && it.fault != null }.joinToString("") { ". ${it.name}: ${it.fault}" }
        return WidgetPainter.views(day, night, text + faults, HubService.open(context))
    }

    /** Draws the devices, and returns the ones that have room. */
    private fun WidgetPainter.all(): List<DeviceUi> {
        val wide = width >= maxOf(240f, 11.8f * em)
        val tall = height >= if (wide) 85 + 6.2f * em else 4.3f * em + 88
        return when {
            devices.isEmpty() -> devices.also { if (tall && !wide) square(null, EMPTY) else beside(null, inside(), EMPTY) }
            wide && devices.any { it.flowsNow } && height >= 5.4f * em + 180 -> {
                // In a line with a tube, the name stands next to the number.
                val room = width * 0.84f - 68 - number("88.8 W", sp(30f), 1000f).width
                if (Model.entries.all { line(it.short, sp(15f), 600, room) != null }) list() else rows()
            }
            wide && tall -> shelf()
            wide -> grid()
            tall -> rows()
            else -> alone(inside().apply { inset(if (height < 64) 9f else 1f, -1f) }, 44f)
        }
    }

    /** The total without a place for the devices. A fault is more important than the total. */
    private fun WidgetPainter.alone(box: RectF, size: Float): List<DeviceUi> {
        val faulty = devices.find { it.live && it.fault != null }
        if (faulty != null) alarmed(true) { column(inside().apply { if (height < 64) inset(3f, 0f) }, listOf(Part(faulty.name, 15f, 600, 2), Part(faulty.fault!!, 13f, lines = 2, short = "Fault"))) }
        else sky(RectF(0f, 0f, width, height)) { if (devices.none { it.live }) offline(box) else sum(box, size, note(devices)) }
        return devices
    }

    /** What the widget shows before the owner adds a device. */
    private fun WidgetPainter.square(device: DeviceUi?, text: List<Part>) {
        val box = inside()
        val words = column(RectF(box.left, box.top + box.height() * 0.4f, box.right, box.bottom), text, 1f)
        photo(device, RectF(box.left, box.top, box.left + box.width() * 0.8f, minOf(words.top - 12, box.top + 150)), down = 0f)
    }

    private fun line() = totalLine(devices, now, live)

    /** The number of devices that the total comes from. If some of them are not [shown], it says so. */
    private fun note(shown: List<DeviceUi>): String {
        val hidden = devices.count { it.live && it !in shown }
        return (if (devices.size == 1) "1 device" else "${devices.count { it.live }} of ${devices.size} devices") + if (hidden > 0) ", $hidden not shown" else ""
    }

    /** The background of the total, like the header of the app. It is paler while no power flows. */
    private fun WidgetPainter.sky(box: RectF, content: () -> Unit) {
        box(tint(0).run { if (devices.delivered() >= 0.05) fill else track }, box, 0f, 0f, 0f, 0f)
        inked(tint(0).ink, content)
    }

    private fun WidgetPainter.offline(box: RectF) = column(box, listOf(Part("No device connected", 16f, 600, 3, short = "Offline")))

    /** The total over its [note] and its line. The line leaves first when the room is small, and then the note. */
    private fun WidgetPainter.sum(box: RectF, size: Float, note: String) {
        val small = sp(size * 0.3f)
        val notes = listOf(note, note.substringBefore(',')).firstNotNullOfOrNull { text -> wrap(text, small, 500, box.width(), 2).takeIf { it.size <= (if (',' in note) 2 else 1) && box.height() > 2.7f * it.size * small } }.orEmpty()
        for ((text, line) in listOf(notes to 28f, notes to 0f, notes.take(1).filter { ',' !in note } to 0f, emptyList<Line>() to 0f)) {
            val under = text.size * 1.4f * small
            val number = number(watts(devices.delivered()), minOf(sp(size), (box.height() - under - line) / CAP).coerceAtLeast(1f), box.width())
            if (number.size < 0.55f * sp(size) && (line > 0 || text.isNotEmpty())) continue
            val base = box.centerY() + (number.size * CAP - under - line) / 2
            if (line > 0) trail(line(), RectF(box.left, base + under + 8, box.right - 4, base + under + line))
            draw(number, box.left, base)
            text.forEachIndexed { i, row -> draw(row, box.left, base + (i + 1) * 1.4f * small) }
            return
        }
    }

    /** The total on the sky with a note about the [shown] devices and its line, and the sheet for the devices under it. Returns where the sheet starts. */
    private fun WidgetPainter.total(shown: List<DeviceUi> = devices): Float {
        val connected = devices.any { it.live }
        val small = sp(13f)
        val number = number(watts(devices.delivered()), minOf(sp(46f), height * 0.215f), width * 0.6f)
        val text = if (!connected) words("No device connected", sp(18f), 600, width - 36)
            else line(note(shown), small, 500, width - 36) ?: words(note(shown).substringBefore(','), small, 500, width - 36)
        val base = 17 + if (connected) number.size * CAP else sp(18f) * CAP
        val sheet = if (connected) base + 1.55f * small + 13 else base + 17
        sky(RectF(0f, 0f, width, height)) {
            if (connected) {
                val left = 18 + maxOf(number.width, text.width) + 22
                trail(line(), RectF(left, 12f, width, sheet - 12), 3f, water = 30f)
                draw(number, 18f, base)
                draw(text, 18f, base + 1.55f * small)
            } else draw(text, 18f, base)
        }
        box(colors.surfaceContainer, RectF(0f, sheet, width, height), SHEET, SHEET, 0f, 0f)
        return sheet
    }

    /** What stands at the place of the number: the level or the watts of a device, or one word if it has neither. */
    private fun WidgetPainter.state(d: DeviceUi, value: Float, size: Float, room: Float) = when {
        d.live && d.fault != null -> words("Fault", size, 600, room)
        !d.live -> line(d.note, size, 400, room) ?: words(d.shortNote, size, 400, room)
        d.empty -> words("Idle", size, 400, room)
        else -> number(d.value, value, room, d.charging)
    }

    /** Puts a box in the color of a fault under [content], if the device [d] has one. */
    private fun WidgetPainter.place(d: DeviceUi, box: RectF, content: () -> Unit) {
        val fault = d.live && d.fault != null
        if (fault) box(colors.errorContainer, box, 16f, 16f, 16f, 16f)
        inkedIf(fault, content)
        touch(box, describe(d), HubService.open(context, d.address))
    }

    private fun WidgetPainter.inkedIf(fault: Boolean, content: () -> Unit) = if (fault) inked(colors.onErrorContainer, content) else content()

    /** The total, and the products on one shelf under it. All columns have the same width, and all names have the same letters. */
    private fun WidgetPainter.shelf(): List<DeviceUi> {
        val columns = ((width - 40 + AIR) / (5.6f * em)).toInt().coerceIn(1, 6)
        val sheet = measured { total() }
        // Large text leaves no room for products over it, so they stand next to it, in two columns.
        if (columns > 1 && devices.size > 1 && height - sheet - 35 - 3.5f * em < 28 && !tight((width - 40 - AIR) / 2)) return devices.rank(4).also {
            total(it)
            cells(RectF(24f, sheet + 7, width - 16, height - 8), it, 2, 20f)
        }
        val shown = devices.rank(columns)
        val connected = devices.any { it.live }
        val box = RectF(20f, total(shown) + 11, width - 20, height - 15)
        if (shown.size == 1) return shown.also { (d) ->
            place(d, RectF(GAP, box.top - 4, width - GAP, height - GAP)) { beside(d, RectF(box).apply { inset(-3f, 0f) }, text(d, (box.height() / 85).coerceIn(1f, 1.25f)).filter { !it.number || d.battery != null }, tube = true) }
        }
        val step = (box.width() + AIR) / shown.size
        val room = step - AIR
        val size = sp(if (shown.size > 3) 12f else 13f)
        val names = names(shown.map { it.name }, size, 400, room, shown.map { 2 })
        val base = box.bottom - (0.2f + 1.42f + 1.25f * (names.maxOf { it.size } - 1)) * size
        val floor = if (connected) base - sp(20f) * CAP - 9 else base + 1.42f * size - size * CAP - 9
        val high = minOf(floor - box.top, room / WIDEST, 150f)
        shown.forEachIndexed { i, d ->
            val x = box.left + i * step
            place(d, RectF(x - AIR / 2, box.top - 5, x + room + AIR / 2, height - GAP)) {
                if (high > 28) photo(d, RectF(x, floor - high, x + room, floor))
                // The title says it for all of them.
                if (connected) draw(state(d, sp(20f), sp(13f), room), x, base)
                names[i].forEachIndexed { n, line -> draw(line, x, base + (1.42f + 1.25f * n) * size) }
            }
        }
        return shown
    }

    /** Whether the longest name of a product needs two lines in this [room]. */
    private fun WidgetPainter.tight(room: Float) = Model.entries.any { line(it.short, sp(12f), 400, room) == null }

    /** The total at the start of a low widget, and next to it a sheet with a cell for each device. */
    private fun WidgetPainter.grid(): List<DeviceUi> {
        // The corners of a low widget are half circles.
        val box = inside().apply { left += if (height < 64) 9f else 1f }
        val wide = 5.7f * em
        val left = box.left + wide + 13
        val place = RectF(left + 14, 7f, width - 12, height - 7)
        // Very large text needs the whole widget for the total.
        if (place.height() < 2.6f * em || place.width() < 4 * em || tight(place.width()) && place.height() < 4.1f * em) return alone(box, 40f)
        val columns = (3 downTo 2).find { !tight((place.width() - AIR * (it - 1)) / it) } ?: 1
        // In a narrow cell, the name of a product needs two lines.
        val rows = (place.height() / ((if (tight(place.width())) 3.8f else 2.75f) * em)).toInt().coerceAtLeast(1)
        val shown = devices.rank(minOf(rows * columns, 6))
        sky(RectF(0f, 0f, width, height)) { RectF(box.left, box.top, box.left + wide, box.bottom).let { if (devices.none { d -> d.live }) offline(it) else sum(it, 38f, note(shown)) } }
        box(colors.surfaceContainer, RectF(left, 0f, width, height), SHEET, 0f, 0f, SHEET)
        // Two devices stand next to each other, and four of them in a square.
        cells(place, shown, if (shown.size <= 2) minOf(columns, shown.size) else maxOf(minOf(columns, 2), (shown.size + rows - 1) / rows), 18f)
        return shown
    }

    /** The total over one line for each device. */
    private fun WidgetPainter.rows(): List<DeviceUi> {
        val least = CAP * sp(20f) + if (tight(width - 25)) 2.8f * sp(12f) + 8 else 1.65f * sp(13f) + 8
        // The sheet starts at the same height for every note.
        val top = measured { total() } + 8
        // Under very large text, no name has room for its two lines.
        if (height - 9 - top < least - 3) return alone(inside(), 44f)
        val shown = devices.rank(((height - 9 - top) / least).toInt().coerceAtLeast(1))
        total(shown)
        cells(RectF(15f, top, width - 10, height - 9), shown, 1, 20f)
        return shown
    }

    /** Cells in [columns], each with a product next to its number and its name. All names have the same letters. [value] is the size of a number. */
    private fun WidgetPainter.cells(box: RectF, shown: List<DeviceUi>, columns: Int, value: Float) {
        val rows = (shown.size + columns - 1) / columns
        val wide = (box.width() - AIR * (columns - 1)) / columns
        val high = minOf(box.height() / rows, maxOf(92f, 4.4f * em))
        var large = 1f
        fun size() = sp(if (columns > 1 || wide < 9.5f * em) 12f else 13f) * large
        // The height of the number and of one line, and whether a second one has room.
        fun text() = CAP * sp(value) * large + 1.62f * size()
        fun second() = high - text() - 5 > 1.15f * size()
        // A name in two lines leaves more of the width to the product. Without room for the longest name of a product, the picture leaves.
        val two = rows == 1 && columns > 1 && second()
        val slot = minOf((high - 8) * WIDEST, wide * if (columns == 1) 0.25f else if (two) 0.4f else 0.24f).takeIf { if (two) wide - it - 10 > 4.4f * em else !tight(wide - it - 10) } ?: 0f
        val room = wide - if (slot > 0) slot + 10 else 0f
        fun names() = names(shown.map { it.name }, size(), 400, room, shown.map { if (second()) 2 else 1 })
        large = (high / (3.5f * em)).coerceIn(1f, 1.2f)
        // Large letters must not cost letters.
        val names = names().takeIf { all -> all.flatten().none(Line::cut) } ?: run { large = 1f; names() }
        val size = size()
        val lines = names.maxOf { it.size }
        val top = box.top + if (columns > 1) (box.height() - rows * high) / 2 else 0f
        shown.forEachIndexed { i, d ->
            val cell = RectF(0f, 0f, wide, high).apply { offset(box.left + i % columns * (wide + AIR), top + i / columns * high) }
            place(d, RectF(cell.left - 7, cell.top + 1, minOf(cell.right + 6, width - 7), cell.bottom - 1)) {
                if (slot > 0) photo(d, RectF(cell.left, cell.top + 4, cell.left + slot, cell.bottom - 4), 0.5f)
                val base = cell.centerY() - (text() + 1.25f * size * (lines - 1)) / 2 + sp(value) * large * CAP
                draw(state(d, sp(value) * large, sp(13f) * large, room), cell.right - room, base)
                names[i].forEachIndexed { n, line -> draw(line, cell.right - room, base + (1.42f + 1.25f * n) * size) }
            }
        }
    }

    /** The total, and a line with a tube for each device, as on the start page. */
    private fun WidgetPainter.list(): List<DeviceUi> {
        val least = maxOf(52f, 3.6f * em)
        val top = measured { total() } + 8
        val shown = devices.rank(((height - 10 - top) / least).toInt().coerceIn(1, 7))
        total(shown)
        val high = minOf((height - 10 - top) / shown.size, 96f)
        val slot = minOf((high - 14) * WIDEST, width * 0.16f)
        val left = 18 + slot + 16
        val right = width - 20
        val numbers = shown.map { if (it.flowsNow) number(it.value, minOf(sp(30f), high * 0.42f), width * 0.34f, it.charging) else null }
        shown.forEachIndexed { i, d ->
            val box = RectF(GAP + 2, top + i * high, width - GAP - 2, top + (i + 1) * high)
            place(d, RectF(box).apply { inset(0f, 2f) }) {
                photo(d, RectF(18f, box.top + 7, 18 + slot, box.bottom - 7), 0.5f)
                val number = numbers[i]
                val room = right - left - if (number != null) number.width + 14 else 0f
                if (number != null && d.fills) {
                    // The name and the number stand on one line, and the tube lies under them.
                    val base = box.centerY() + number.size * CAP / 2 - 8
                    draw(number, right, base, 1f)
                    val name = words(d.name, sp(15f), 600, room)
                    draw(name, left, base - (number.size - name.size) * CAP / 2)
                    tube(d, RectF(left, base + 11, right, base + 20))
                } else {
                    if (number != null) draw(number, right, box.centerY() + number.size * CAP / 2, 1f)
                    column(RectF(left, box.top + 5, left + room, box.bottom - 5), listOf(Part(d.name, 15f, 600), Part(if (d.live) d.status() else d.note, 13f, lines = 2, short = if (d.fault != null) "Fault" else null)))
                }
            }
        }
        return shown
    }

    // ---- The notification

    /** The width of the open notification in dp. The shade needs the other 120 dp for the icon and the edges. */
    private val noticeWidth = minOf(context.resources.configuration.smallestScreenWidthDp, 480) - 120f
    private val textScale = context.resources.configuration.fontScale

    /** Draws a picture for each theme into the view [id]. */
    private fun RemoteViews.paint(id: Int, width: Float, height: Float, paint: WidgetPainter.(RectF) -> Unit) {
        val (day, night) = both(SizeF(width, height), 1) { paint(RectF(0f, 0f, width, height)) }.map { Icon.createWithBitmap(it.picture) }
        setIcon(id, "setImageIcon", day, night)
    }

    /** The product alone, for a notification that has the template of the system. */
    fun photo(device: DeviceUi): Icon =
        Icon.createWithBitmap(WidgetPainter(context, SizeF(48f, 48f), dark = context.resources.configuration.isNightModeActive).apply { photo(device, RectF(0f, 0f, 48f, 48f), 0.5f) }.picture)

    /** The closed notification: its [title] and its [text], and up to two products. */
    fun closed(title: String, text: String) = RemoteViews(context.packageName, R.layout.notice_line).apply {
        setTextViewText(R.id.title, title)
        setTextViewText(R.id.text, text)
        // The text needs its room first.
        val pair = devices.urgent().take(((noticeWidth - 44 - 120 * textScale) / 42).toInt().coerceIn(0, 2))
        if (pair.isEmpty()) setViewVisibility(R.id.photo, View.GONE)
        // A power bank is narrower than a charger, so the gap counts from the product itself.
        else paint(R.id.photo, 42f * pair.size - 6, 44f) { pair.foldRight(it.right) { d, right -> photo(d, RectF(0f, 0f, right, 44f), 1f).left - 8 } }
    }

    /** The open notification: a row for each device, and the [total] over them if more than one delivers power. */
    fun open(total: String) = RemoteViews(context.packageName, R.layout.notice).apply {
        setTextViewText(R.id.title, total)
        if (devices.sources().count { it.watts >= 0.05 } < 2) setViewVisibility(R.id.title, View.GONE)
        val shown = devices.filter { it.live }.ifEmpty { devices }.rank(4)
        // A shade can keep the views between two updates.
        removeAllViews(R.id.rows)
        for (d in shown) addView(R.id.rows, row(d, shown.size))
    }

    /** One of [rows] devices. The text and its colors come from the system, and only the pictures have the colors of the app. */
    private fun row(d: DeviceUi, rows: Int) = RemoteViews(context.packageName, R.layout.notice_row).apply {
        val value = d.word.takeIf { d.live }
        // In a narrow shade or with large text, the number leaves its line to the name.
        val beside = value != null && noticeWidth >= 230 * textScale
        setTextViewText(R.id.name, d.name)
        setInt(R.id.name, "setMaxLines", if (rows > 3) 1 else 2)
        if (beside) setTextViewText(R.id.value, value) else setViewVisibility(R.id.value, View.GONE)
        setTextViewText(R.id.detail, if (beside || value == null) d.detail else if (rows > 2) value else "$value • ${d.detail}")
        setInt(R.id.detail, "setMaxLines", if (rows > 2) 1 else 2)
        if (noticeWidth < 140 * textScale) setViewVisibility(R.id.photo, View.GONE) else paint(R.id.photo, 40f, 44f) { photo(d, it, 0.5f) }
        val fault = d.live && d.fault != null
        if (fault || d.fills) paint(R.id.tube, noticeWidth - 52, 8f) {
            // Every phone has another card, so the liquids bring their own background.
            box(if (fault) colors.error else colors.surfaceContainerHighest, it, 4f, 4f, 4f, 4f)
            if (!fault) tube(d, it)
        } else setViewVisibility(R.id.tube, View.GONE)
        val air = ((if (rows > 3) 2 else 6) * context.resources.displayMetrics.density).roundToInt()
        setViewPadding(R.id.row, 0, air, 0, air)
        setOnClickPendingIntent(R.id.row, HubService.open(context, d.address))
    }

    private companion object {
        /** The least height of a tile, compared with the size of its text. */
        const val LOW = 1.95f

        /** The space between two tiles. */
        const val TILE_GAP = 5f

        /** The space between two devices next to each other. */
        const val AIR = 14f

        /** The corners of the sheet with the devices. */
        const val SHEET = 24f

        val EMPTY = listOf(Part("Add a device", 16f, 600, 2, short = "Add"), Part("Tap to start", 14f, spare = true))
    }
}

/** The [count] items with the highest [rank], in their old order. */
private fun <T> List<T>.strongest(count: Int, rank: (T) -> Int): List<T> = sortedByDescending(rank).take(count).toSet().let { best -> filter { it in best } }

/** The devices for a place with room for [count] of them: first the ones with a fault, and then the strongest ones. Steps of 10 W keep them from changing places all the time. */
fun List<DeviceUi>.rank(count: Int) = strongest(count) { d -> if (!d.live) -1 else if (d.fault != null) Int.MAX_VALUE else (d.flow / 10).roundToInt() }

/** Why a widget has no number for this device. */
val DeviceUi.note get() = if (link == Link.NEEDS_TOKEN) "Needs its token" else "Not connected"
private val DeviceUi.shortNote get() = if (link == Link.NEEDS_TOKEN) "No token" else "Offline"

/** The number of a device in the notification. */
private val DeviceUi.word get() = if (fault != null) "Fault" else value

/** What stands under the number of a device in the notification: the watts of its ports, or what its battery does. */
val DeviceUi.detail get() = when {
    !live -> note
    fault != null -> fault
    else -> ports.filter { battery == null && it.flows && it.label != INPUT }.joinToString { "${it.label}\u00A0${calmWatts(it.watts)}" }.glued().ifEmpty {
        // Without power, a battery reports a time that means nothing.
        flowing?.let { "${status()}, $it".glued() } ?: copy(battery = battery?.copy(minutesLeft = null)).status()
    }
}

/** The devices for a place with room for few of them. The watts have a place of their own, so a fault and a battery come before the chargers. */
private fun List<DeviceUi>.urgent() = filter { it.live }.ifEmpty { this }.sortedWith(compareBy({ it.fault == null }, { it.battery == null }))

/** The title of the notification, and a text for each device. A watch shows nothing else. Of several devices, a closed notification has room for the first one. */
fun headline(devices: List<DeviceUi>): Pair<String, List<String>> {
    val first = devices.urgent()
    // A long name leaves no room for the number.
    fun DeviceUi.brief() = if (name.length > 16) model?.short ?: name else name
    return when {
        first.none { it.live } -> "Looking for your devices" to listOf(first.joinToString { it.brief() })
        first.size == 1 -> first[0].run { word to listOf(detail) }
        else -> watts(devices.delivered()) to first.map { "${it.word} • ${it.brief()}" }
    }
}

/** Whether the device is on, but has nothing to show: no battery, and no port with power. */
private val DeviceUi.empty get() = battery == null && ports.none { it.flows }

/** The ports without power, such as "C3 idle" or "A off". */
private val DeviceUi.quiet get() = ports.filter { !it.flows && it.label != INPUT }.groupBy({ if (it.on == false) "off" else "idle" }, { it.label })
    .map { (state, labels) -> "${labels.joinToString(" and ")} $state" }.joinToString().ifEmpty { null }

private val String.short get() = replace(Regex(" (in use|left|until full|mode)$"), "")
