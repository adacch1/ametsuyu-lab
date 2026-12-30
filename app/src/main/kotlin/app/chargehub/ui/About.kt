@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.chargehub.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.ConnectivityManager
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import app.chargehub.BuildConfig
import app.chargehub.Hub
import app.chargehub.Model
import app.chargehub.PAGE
import app.chargehub.R
import app.chargehub.Release
import app.chargehub.Update
import app.chargehub.clock
import app.chargehub.glued
import app.chargehub.unfinished
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Says when the app looked for a new version. */
fun checkedAt(checked: Long, now: ZonedDateTime): String {
    if (checked == 0L) return "Not checked for updates yet"
    val then = Instant.ofEpochMilli(checked).atZone(now.zone)
    val time = clock(then.hour * 60 + then.minute)
    return when (ChronoUnit.DAYS.between(then.toLocalDate(), now.toLocalDate())) {
        0L -> "Checked today at $time"
        1L -> "Checked yesterday at $time"
        else -> "Checked on ${then.format(DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH))}"
    }
}

/** The mascot, the version, and the last look for a new one. */
@Composable
fun VersionHeader(update: Update) = Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 24.dp, bottom = LAP + 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text("Version", color = Glow.ink, style = MaterialTheme.typography.titleMedium)
        Reading(BuildConfig.VERSION_NAME, 80.sp, Modifier.offset(x = (-2).dp), fit = true)
        Text(if (update.step == Update.Step.CHECK) "Looking for a new version" else checkedAt(update.checked, ZonedDateTime.now()), Modifier.padding(top = 2.dp), Glow.ink, style = MaterialTheme.typography.titleMedium)
    }
    Image(painterResource(R.drawable.ametsuyu), null, Modifier.size(if (largeText) 88.dp else 128.dp).clip(MaterialShapes.Cookie9Sided.toShape()))
}

/** What the owner can do about updates: look for one, or install it. */
@Composable
fun UpdateBlock(hub: Hub, update: Update) {
    val context = LocalContext.current
    val flash by hub.flash.collectAsState()
    val recording by hub.recording.collectAsState()
    val pictures by hub.pictures.collectAsState()
    var reading by rememberSaveable { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val release = update.release
    val waits = unfinished(flash, recording, pictures)
    val start = { if (context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered) asking = true else hub.updates.start() }
    if (update.problem != null) Warning(update.problem)
    if (release != null) Tinted(2) { UpdateTile(update, release, waits, { reading = true }, start, hub.updates::cancel) }
    else Pair(
        { QuietTile("Check for updates", if (update.step != null) "Looking" else if (update.problem != null) "Try again" else if (update.checked > 0) "Up to date" else null, it, R.drawable.ic_refresh, enabled = update.step == null, onClick = { hub.updates.check() }) },
        { QuietTile("What's new", "In version ${BuildConfig.VERSION_NAME}", it, R.drawable.ic_description, onClick = { reading = true }) },
    )
    if (reading) {
        if (release == null) NewsSheet(BuildConfig.VERSION_NAME, BuildConfig.NEWS, "Close", { reading = false })
        else NewsSheet(release.version, release.news, "Update", { reading = false }, enabled = update.step == null && waits == null, onAction = start)
    }
    if (asking && release != null) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Use mobile data?") },
        text = { Text("The update has ${megabytes(release.size)}, and this connection can cost money.".glued()) },
        confirmButton = { TextButton({ asking = false; hub.updates.start() }, ButtonDefaults.shapes()) { Text("Download") } },
        dismissButton = { TextButton({ asking = false }, ButtonDefaults.shapes()) { Text("Cancel") } },
    )
}

private fun megabytes(bytes: Long) = "%.1f MB".format(bytes / 1e6)

/** The new version, and how far its installation is. */
@Composable
private fun UpdateTile(update: Update, release: Release, waits: String?, onNews: () -> Unit, onStart: () -> Unit, onCancel: () -> Unit) {
    val step = update.step
    val (title, text) = when {
        step == Update.Step.DOWNLOAD -> "Downloading version ${release.version}" to "${megabytes((release.size * update.progress).toLong())} of ${megabytes(release.size)}"
        step == Update.Step.INSTALL -> "Installing version ${release.version}" to "If Android asks, confirm the update. The app closes for a moment."
        waits != null -> "Version ${release.version} is ready" to "The update waits for $waits."
        else -> "Version ${release.version} is ready" to "${megabytes(release.size)}. Your devices and your history stay."
    }
    NoticeTile(title, text, R.drawable.ic_system_update) {
        if (step == Update.Step.DOWNLOAD || step == Update.Step.INSTALL) {
            val stroke = with(LocalDensity.current) { Stroke(6.dp.toPx(), cap = StrokeCap.Round) }
            val bar = Modifier.fillMaxWidth().height(16.dp)
            if (step == Update.Step.DOWNLOAD) LinearWavyProgressIndicator({ update.progress }, bar, Glow.ink, Glow.track, stroke, stroke) else LinearWavyProgressIndicator(bar, Glow.ink, Glow.track, stroke, stroke)
            TileButton("Cancel", Modifier.fillMaxWidth(), onClick = onCancel)
        } else Pair(
            { TileButton("What's new", it, onClick = onNews) },
            { TileButton("Update", it, strong = true, enabled = step == null && waits == null, onClick = onStart) },
        )
    }
}

/** What changed in [version]. */
@Composable
fun NewsSheet(version: String, news: String, action: String, onClose: () -> Unit, enabled: Boolean = true, onAction: () -> Unit = {}) = Sheet(onClose) { leave ->
    Text("What's new in $version", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val link = MaterialTheme.colorScheme.primary
        for (line in lines(news)) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (line.startsWith("- ")) Text("•", color = Glow.mark, style = MaterialTheme.typography.bodyLarge)
            Text(marked(line.removePrefix("- "), link), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        }
    }
    MainButton(action, enabled = enabled) { leave(onAction) }
}

/** The paragraphs and the list items of [news], one line for each. */
fun lines(news: String): List<String> = if (news.isBlank()) emptyList() else paragraphs(news.replace("\r", "")).flatMap { it.split('\n') }

private val MARKS = Regex("""\*\*(.+?)\*\*|`(.+?)`|\[([^]]+)]\((https://[^)\s]+)\)""")

/** Turns the Markdown marks in [text] into styles. A link opens in the browser. */
fun marked(text: String, link: Color): AnnotatedString = buildAnnotatedString {
    var at = 0
    for (mark in MARKS.findAll(text)) {
        append(text, at, mark.range.first)
        val (bold, code, name, url) = mark.destructured
        if (name.isNotEmpty()) withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(link, textDecoration = TextDecoration.Underline)))) { append(name) }
        else if (bold.isNotEmpty()) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(bold) }
        else append(code)
        at = mark.range.last + 1
    }
    append(text, at, text.length)
}

/** What ran on real devices so far. The README has the same facts. */
private val TESTED = listOf(Model.CHARGER_160 to "Readings", Model.BANK_26K to "Battery", Model.CUK_CABLE to "Readings", Model.CUK_BRICK to null)

/** The supported devices, and what ran on real hardware. */
@Composable
fun HardwareTile() = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(TILE)).background(boxColor).padding(horizontal = 12.dp, vertical = 20.dp), Arrangement.spacedBy(16.dp)) {
    Column(Modifier.padding(horizontal = 8.dp), Arrangement.spacedBy(2.dp)) {
        Text("Tested on real devices", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Note("Everything else ran only on simulated devices.")
    }
    Row(Modifier.fillMaxWidth()) {
        for ((model, works) in TESTED) Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
            ProductPhoto(model, Modifier.height(72.dp).fillMaxWidth(), model.title)
            val tone = tint(if (works != null) 2 else 3)
            FitText(works ?: "Not yet", MaterialTheme.typography.labelMedium.copy(color = tone.ink), Modifier.padding(horizontal = 2.dp).background(tone.fill, CircleShape).padding(horizontal = 10.dp, vertical = 3.dp))
        }
    }
}

/** The pages about the app. All but the licenses are on GitHub. */
@Composable
fun AboutLinks(hub: Hub, open: (String) -> Unit) {
    val context = LocalContext.current
    fun browse(page: String): () -> Unit = {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, (PAGE + page).toUri()))
        } catch (e: ActivityNotFoundException) {
            hub.messages.tryEmit("This phone has no app that opens web pages.")
        }
    }
    Pair(
        { LinkTile("Report a problem", "Opens GitHub", R.drawable.ic_bug_report, 3, it, browse("/issues/new/choose")) },
        { LinkTile("Source code", "Open for everyone", R.drawable.ic_code, 1, it, browse("")) },
    )
    Pair(
        { LinkTile("Privacy", "Your data stays on your phone", R.drawable.ic_lock, 0, it, browse("/blob/v${BuildConfig.VERSION_NAME}/PRIVACY.md")) },
        { LinkTile("Licenses", "The projects in this app", R.drawable.ic_description, 2, it) { open("licenses") } },
    )
}

@Composable
private fun LinkTile(title: String, help: String, @DrawableRes icon: Int, liquid: Int, modifier: Modifier, onClick: () -> Unit) = Tinted(liquid) {
    Column(modifier.clip(RoundedCornerShape(TILE)).background(boxColor).clickable(onClick = onClick).padding(20.dp), Arrangement.spacedBy(16.dp)) {
        Badge(icon, Glow.fill, Glow.ink)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMediumEmphasized)
            Note(help)
        }
    }
}
