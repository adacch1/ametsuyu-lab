@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.chargehub

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.chargehub.ui.DevicePhoto
import app.chargehub.ui.EmptyState
import app.chargehub.ui.Glow
import app.chargehub.ui.RenameDialog
import app.chargehub.ui.Screen
import app.chargehub.ui.SymbolButton
import app.chargehub.ui.TILE
import app.chargehub.ui.boxColor
import app.chargehub.ui.status

/** Asks for the device of a widget. The launcher opens it for a new widget, and for **Reconfigure**. */
class WidgetSetup : HubActivity() {
    private val id by lazy { intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) }
    private val result get() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Without a choice, the launcher adds no widget.
        setResult(RESULT_CANCELED, result)
        // Every app can open this screen, so the ID can be wrong.
        if (AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider != ComponentName(this, DeviceWidget::class.java)) finish()
    }

    @Composable
    override fun Content() {
        val devices by hub.devices.collectAsState()
        var renaming by rememberSaveable { mutableStateOf<String?>(null) }
        DevicePicker(devices, HubWidget.chosen(this, id), ::finish, { startActivity(Intent(this, MainActivity::class.java)) }, { renaming = it }) {
            HubWidget.choose(this, id, it)
            setResult(RESULT_OK, result)
            finish()
        }
        devices.find { it.address == renaming }?.let { RenameDialog(hub, it) { renaming = null } }
    }

    companion object {
        /** Asks for another device for widget [id]. */
        fun open(context: Context, id: Int): PendingIntent {
            // Without the flags, Android brings back a screen that still belongs to another widget.
            val setup = Intent(context, WidgetSetup::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            return PendingIntent.getActivity(context, id, setup, PendingIntent.FLAG_IMMUTABLE)
        }
    }
}

/** The devices that a widget can show. The one at the address [chosen] glows. */
@Composable
fun DevicePicker(devices: List<DeviceUi>, chosen: String?, onBack: () -> Unit, onOpen: () -> Unit, onRename: (String) -> Unit, onChoose: (String) -> Unit) = Screen("Choose a device", onBack = onBack) {
    if (devices.isEmpty()) item {
        EmptyState(R.drawable.ic_electrical_services, "Add your first device", "Add a device in Ametsuyu Lab, and then come back to this widget.") {
            Button(onOpen, ButtonDefaults.shapes()) { Text("Open Ametsuyu Lab") }
        }
    }
    items(devices, key = { it.address }) { device ->
        val here = device.address == chosen
        val colors = MaterialTheme.colorScheme
        CompositionLocalProvider(LocalContentColor provides if (here) Glow.ink else colors.onSurface) {
            Row(
                Modifier.padding(bottom = 6.dp).fillMaxWidth().clip(RoundedCornerShape(TILE)).background(if (here) Glow.fill else boxColor)
                    .selectable(here, role = Role.RadioButton) { onChoose(device.address) }
                    .heightIn(min = 104.dp).padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
            ) {
                DevicePhoto(device, Modifier.size(56.dp, 88.dp))
                Column(Modifier.weight(1f)) {
                    Text(device.name, style = MaterialTheme.typography.titleMediumEmphasized.copy(lineBreak = LineBreak.Heading), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    val note = when {
                        here -> "In this widget"
                        device.live -> "${device.value}, ${device.status()}".glued()
                        // A tap chooses the device here, so the text must not promise the page for the token.
                        device.link == Link.NEEDS_TOKEN -> device.note
                        else -> device.status()
                    }
                    Text(note, color = if (here) Glow.ink else colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
                SymbolButton(R.drawable.ic_edit, "Rename ${device.name}", { onRename(device.address) })
            }
        }
    }
}
