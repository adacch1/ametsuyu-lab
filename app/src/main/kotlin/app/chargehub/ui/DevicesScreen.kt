@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.chargehub.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.chargehub.BLUETOOTH_OFF
import app.chargehub.DeviceUi
import app.chargehub.Hub
import app.chargehub.INPUT
import app.chargehub.Link
import app.chargehub.Model
import app.chargehub.Port
import app.chargehub.R
import app.chargehub.calmWatts
import app.chargehub.delivered
import app.chargehub.duration
import app.chargehub.glued
import app.chargehub.totalLine
import app.chargehub.watts

@Composable
fun DevicesScreen(hub: Hub, open: (String) -> Unit) {
    val devices by hub.devices.collectAsState()
    val tick by hub.history.ticks.collectAsState()
    val update by hub.updates.state.collectAsState()
    var adding by rememberSaveable { mutableStateOf(false) }
    val live = devices.any { it.live }
    val line = remember(tick, devices.size) { totalLine(devices, System.currentTimeMillis(), hub.history::live) }
    val add = {
        adding = true
        hub.scan()
    }
    GlowPage(
        title = if (live) watts(devices.delivered()) else "Ametsuyu Lab",
        label = "Ametsuyu Lab",
        glows = devices.delivered() >= 0.05,
        actions = {
            SymbolButton(R.drawable.ic_add, "Add device", add)
            Avatar(update.release != null) { open("settings") }
        },
        sky = { Rain(devices.delivered() >= 0.05, Modifier.fillMaxWidth().height(360.dp)) },
        header = {
            if (live) Total(devices.delivered(), line)
            // An empty flask waits for rain.
            else FlaskHeader(if (devices.isEmpty()) "Add your first device" else "No device connected", 0f)
        },
    ) {
        if (devices.isEmpty()) {
            Text(
                "Ametsuyu Lab shows the power of every port on Anker Prime and CUKTECH devices. Close the vendor app first, because each device accepts one connection at a time.",
                Modifier.padding(horizontal = 4.dp, vertical = 8.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
            )
            MainButton("Add device", onClick = add)
        }
        if (devices.any { it.message == BLUETOOTH_OFF }) BluetoothButton()
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PauseTile(hub)
            for (device in devices) key(device.address) { DeviceBlock(device) { open("device:${device.address}") } }
            if (live) RunTile(hub)
        }
        if (live) Actions(hub, devices, open)
    }
    if (adding) AddDeviceSheet(hub, onClose = { adding = false }, onToken = { open("token:$it") })
}

/** The owner's assistant opens the settings. She wears a lantern while an [update] waits there. */
@Composable
private fun Avatar(update: Boolean, onClick: () -> Unit) {
    val lantern = tint(3).mark
    // The gap around the lantern is a hole in the picture, so it fits every background. The button would cut everything off that is outside of it.
    val hang = Modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
        drawContent()
        val at = center + Offset(13.dp.toPx(), -13.dp.toPx())
        drawCircle(Color.Black, 7.dp.toPx(), at, blendMode = BlendMode.Clear)
        drawCircle(lantern, 5.dp.toPx(), at)
    }
    IconButton(onClick, shapes = IconButtonDefaults.shapes(), modifier = if (update) hang else Modifier) {
        Image(painterResource(R.drawable.ametsuyu), if (update) "Settings, an update is ready" else "Settings", Modifier.size(36.dp).clip(CircleShape))
    }
}

/** The total of all devices, and its line. */
@Composable
fun Total(watts: Double, line: List<Double?>, modifier: Modifier = Modifier) = Column(modifier) {
    Text("Delivering now", Modifier.padding(horizontal = 20.dp), Glow.ink, style = MaterialTheme.typography.titleMedium)
    Reading(watts(watts), 96.sp, Modifier.padding(horizontal = 18.dp), fit = true)
    // The sheet covers the lower end of the header.
    Trail(line, Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 40.dp).height(44.dp), 3.5.dp, water = 60.dp)
}

/** How full the tube of a device is: the level of its battery, or how much of its rated power it delivers. */
val DeviceUi.level get() = battery?.let { it.percent / 100f } ?: model?.rated?.let { (watts / it).toFloat().coerceAtMost(1f) }

/** The power into and out of a battery. */
val DeviceUi.flowing get() = battery?.let { listOf((it.inWatts ?: 0.0) to "in", watts to "out").filter { (power) -> power >= 0.05 }.joinToString { (power, way) -> "${watts(power)} $way" }.ifEmpty { null } }

/** One device on the home screen: its product, its number, and a tube with the liquids of its ports, which names each of them. */
@Composable
fun DeviceBlock(device: DeviceUi, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val fault = device.live && device.fault != null
    val (box, ink, quiet) = if (fault) Triple(colors.errorContainer, colors.onErrorContainer, colors.onErrorContainer) else Triple(boxColor, if (device.live) colors.onSurface else colors.onSurfaceVariant, colors.onSurfaceVariant)
    val narrow = LocalWindowInfo.current.containerDpSize.width < 400.dp
    val number = @Composable { if (device.live) Reading(device.value, if (narrow) 32.sp else 36.sp, color = ink) }
    // The ports that say more than the state of the device: the ones with power, and the ones that somebody turned off.
    val ports = if (!device.live || fault || device.battery != null || device.sockets.none { it.flows || it.timerSeconds != null }) emptyList() else device.ports.withIndex().filter { (_, port) -> port.label != INPUT && (port.flows || port.on == false || port.timerSeconds != null) }
    val liquids = if (device.battery != null) listOf(tint(2).mark to 1.0) else ports.filter { it.value.flows }.map { (i, port) -> tint(device.liquid(i)).mark to port.watts }
    val level = device.level?.takeIf { device.live && !fault && liquids.isNotEmpty() }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(TILE)).background(box).clickable(onClick = onClick).padding(start = 16.dp, end = 20.dp, top = 16.dp, bottom = 20.dp),
        Arrangement.spacedBy(if (narrow) 14.dp else 18.dp), Alignment.CenterVertically,
    ) {
        DevicePhoto(device, Modifier.flies("photo ${device.address}").size(60.dp, 84.dp))
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(device.name, Modifier.weight(1f), ink, style = MaterialTheme.typography.titleMediumEmphasized.copy(lineBreak = LineBreak.Heading), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!largeText) number()
            }
            if (largeText) number()
            if (level != null) Tube(liquids, Modifier.padding(top = 6.dp, bottom = 10.dp), glide(level.toDouble()).toFloat())
            if (ports.isEmpty()) Text(listOfNotNull(device.status(), device.flowing).joinToString().glued(), color = quiet, style = MaterialTheme.typography.bodyMedium.copy(lineBreak = LineBreak.Heading), maxLines = 3, overflow = TextOverflow.Ellipsis)
            else Legend(ports.map { (i, port) ->
                val state = if (port.on == false) "off" else if (!port.flows) "idle" else calmWatts(port.watts)
                Triple(if (port.flows) tint(device.liquid(i)).mark else null, port.label, listOfNotNull(state, port.timerSeconds?.let { "off in ${duration(it)}" }).joinToString())
            })
        }
    }
}

/** What the owner can do with all devices at once. */
@Composable
private fun Actions(hub: Hub, devices: List<DeviceUi>, open: (String) -> Unit) {
    val night by hub.nightOn.collectAsState()
    val dimming by hub.dimming.collectAsState()
    val switches = devices.any { d -> d.live && d.ports.any { it.on != null } }
    Column(Modifier.padding(top = 16.dp), Arrangement.spacedBy(8.dp)) {
        Pair(
            {
                val state = if (dimming) "Changing" else if (night) "On" else "Off"
                Tinted(1) { QuietTile("Dim screens", state, it, if (night) R.drawable.ic_light_mode else R.drawable.ic_dark_mode, enabled = !dimming, on = night, onClick = { hub.setNight(!night) }) }
            },
            { QuietTile("Full screen", "For your desk", it, R.drawable.ic_fullscreen, onClick = { open("dashboard") }) },
        )
        if (switches) Pair(
            { QuietTile("All ports off", null, it, R.drawable.ic_power_settings_new, onClick = { hub.switchAll(false) }) },
            { QuietTile("All ports on", null, it, R.drawable.ic_bolt, onClick = { hub.switchAll(true) }) },
        )
    }
}

/** What the device does, in one short line. Its page shows the rest. Without power, a battery reports a time that means nothing. */
fun DeviceUi.status(): String = when (link) {
    Link.CONNECTING -> "Connecting"
    Link.SIGNING_IN -> message ?: "Signing in"
    Link.NEEDS_TOKEN -> "Needs its Xiaomi token. Tap to continue."
    Link.LIVE -> fault ?: "Full".takeIf { charging && battery?.percent == 100 } ?: battery?.minutesLeft?.takeIf { it > 0 && flowing != null }?.let { duration(it * 60) + if (charging) " until full" else " left" }
        ?: when (val used = sockets.count { it.flows }) {
            0 -> if (sockets.isEmpty()) "Connected" else if (sockets.all { it.on == false }) "All ports off" else if (sockets.all { it.idle != null }) "Nothing connected" else "All ports idle"
            else -> "$used of ${sockets.size} ports in use"
        }
    Link.FAILED, Link.WAITING -> message ?: "Not connected"
}.glued()

/** The ports that a plug can use. The input of a cable only measures. */
private val DeviceUi.sockets get() = ports.filter { it.output || it.charges || model != Model.CUK_CABLE }

/** Why the port has no readings, or null when it has some. */
val Port.idle get() = when {
    on == false -> "Off"
    volts < 0.1 && watts < 0.05 -> "Nothing connected"
    else -> null
}

/** The exact readings. The meters round them. */
fun Port.reading() = idle ?: "%.2f V, %.2f A".format(volts, amps).glued()
