package app.chargehub

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.SizeF
import android.widget.RemoteViews
import androidx.core.os.BundleCompat
import kotlin.concurrent.thread

/** The widget for all devices. The launcher finds a placed widget by the name of this class, so the name has to stay. */
open class HubWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == REFRESH) later(context) else super.onReceive(context, intent)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = later(context)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = later(context)

    /** Draws in the background, so that nothing waits while a finger changes the size of a widget. */
    private fun later(context: Context) {
        val result = goAsync()
        thread { try { update(context) } finally { result.finish() } }
    }

    override fun onDeleted(context: Context, ids: IntArray) =
        context.hubPrefs.edit().apply { for (id in ids) remove("widget:$id") }.apply()

    companion object {
        private const val REFRESH = "app.chargehub.REFRESH"

        /** When the app set the alarm, on the clock that never goes back. */
        @Volatile
        private var armed: Long? = null

        /** Returns the address of the device that the owner chose for widget [id]. */
        fun chosen(context: Context, id: Int): String? = context.hubPrefs.getString("widget:$id", null)

        fun choose(context: Context, id: Int, address: String) {
            context.hubPrefs.edit().putString("widget:$id", address).apply()
            thread { update(context.applicationContext) }
        }

        /** Draws every widget. Without a [Hub], no device is connected. An old picture must not land on a newer one. */
        @Synchronized
        fun update(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val all = manager.getAppWidgetIds(ComponentName(context, HubWidget::class.java))
            val one = manager.getAppWidgetIds(ComponentName(context, DeviceWidget::class.java))
            if (all.isEmpty() && one.isEmpty()) return
            val hub = (context.applicationContext as ChargeHubApp).hubOrNull
            val devices = hub?.devices?.value ?: context.hubPrefs.savedDevices()
            val views = WidgetViews(context, devices) { hub?.history?.live(it).orEmpty() }
            for (id in all) manager.draw(id, 382f to 215f, views::all)
            for (id in one) {
                val address = chosen(context, id)
                manager.draw(id, 382f to 215f) { size, sizes -> views.one(devices.find { it.address == address }, size, WidgetSetup.open(context, id), sizes) }
            }
            if (devices.any { it.live }) arm(context)
        }

        /** Sends one layout for each size that the launcher uses, for example one for each orientation. */
        private fun AppWidgetManager.draw(id: Int, default: Pair<Float, Float>, views: (SizeF, Int) -> RemoteViews) {
            val options = getAppWidgetOptions(id)
            val exact = BundleCompat.getParcelableArrayList(options, AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java).orEmpty()
            val sizes = sizesOf(
                exact.map { it.width to it.height },
                options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH), options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH),
                options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT), options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT),
                default,
            )
            updateAppWidget(id, RemoteViews(sizes.map { (width, height) -> SizeF(width, height) }.associateWith { views(it, sizes.size) }))
        }

        /**
         * Draws the widgets once more after the updates stop.
         *
         * Nothing tells a widget that Android ended the app, and old numbers look like live ones.
         * The next update replaces the alarm.
         */
        private fun arm(context: Context) {
            val now = SystemClock.elapsedRealtime()
            if (armed?.let { now - it < 30_000 } == true) return
            armed = now
            val refresh = Intent(context, HubWidget::class.java).setAction(REFRESH)
            context.getSystemService(AlarmManager::class.java).setWindow(
                // Android stretches a shorter window to 10 minutes.
                AlarmManager.ELAPSED_REALTIME, now + 60_000, 600_000, PendingIntent.getBroadcast(context, 0, refresh, PendingIntent.FLAG_IMMUTABLE),
            )
        }
    }
}

/** The widget for one device. [WidgetSetup] asks which one. */
class DeviceWidget : HubWidget()

/**
 * Returns the widths and heights in dp to draw a widget for.
 *
 * A launcher reports the [exact] sizes, or only the limits of both orientations: upright, a widget is narrow and high.
 * If it reports neither, the widget gets its [default] size.
 */
fun sizesOf(exact: List<Pair<Float, Float>>, minWidth: Int, maxWidth: Int, minHeight: Int, maxHeight: Int, default: Pair<Float, Float>) =
    listOf(exact, listOf(minWidth.toFloat() to maxHeight.toFloat(), maxWidth.toFloat() to minHeight.toFloat()), listOf(default))
        .map { sizes -> sizes.filter { (width, height) -> width > 0 && height > 0 }.distinct() }
        .first { it.isNotEmpty() }
        // Android refuses a widget with more sizes.
        .take(16)
