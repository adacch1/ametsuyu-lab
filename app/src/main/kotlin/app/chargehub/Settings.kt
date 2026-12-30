package app.chargehub

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.io.IOException
import java.util.Currency
import java.util.Locale

/** Whether the storage of the app has photos of the products. They belong to the makers, so a published build brings none. */
val SharedPreferences.hasPhotos get() = getBoolean("has_photos", false)

/** Whether the app shows photos of the products, and not drawings. */
val SharedPreferences.photos get() = hasPhotos && getBoolean("photos", true)

fun Context.photo(product: String) = File(filesDir, "photos/$product.webp")

/** Moves the photos of a private build to the storage of the app, so they survive an update to a published build. */
fun Context.keepPhotos() {
    if (hubPrefs.hasPhotos) return
    val photos = assets.list("photos").orEmpty()
    if (photos.isEmpty()) return
    try {
        for (name in photos) {
            val file = photo(name.substringBefore('.')).apply { parentFile!!.mkdirs() }
            assets.open("photos/$name").use { from -> file.outputStream().use(from::copyTo) }
        }
    } catch (e: IOException) {
        // A full phone has no room for them. The app shows its drawings, and tries again at the next start.
        return
    }
    hubPrefs.edit().putBoolean("has_photos", true).apply()
}

/** The choices on the settings screen. */
data class Settings(
    /** 0 follows the system, 1 is light, and 2 is dark. */
    val theme: Int = 0,
    val background: Boolean = true,
    val alerts: Boolean = true,
    val voice: Boolean = false,
    /** Warns when a connected device disappears. */
    val dropAlert: Boolean = false,
    /** The price of one kilowatt-hour. Zero hides all costs. */
    val price: Float = 0f,
    val currency: String = "",
    val lanView: Boolean = false,
    /** Shows photos of the products, and not drawings. */
    val photos: Boolean = false,
    /** Takes the colors from the wallpaper, and not from Ametsuyu. */
    val wallpaper: Boolean = false,
    /** Asks GitHub once a day for a new version. */
    val updates: Boolean = true,
) {
    fun save(prefs: SharedPreferences) = prefs.edit()
        .putInt("theme", theme).putBoolean("background", background).putBoolean("alerts", alerts)
        .putBoolean("voice", voice).putBoolean("dropAlert", dropAlert).putFloat("price", price)
        .putString("currency", currency).putBoolean("lanView", lanView).putBoolean("photos", photos).putBoolean("wallpaper", wallpaper)
        .putBoolean("updates", updates).apply()

    companion object {
        private fun localCurrency() = runCatching { Currency.getInstance(Locale.getDefault()).currencyCode }.getOrNull().orEmpty()

        fun load(p: SharedPreferences) = Settings().let {
            Settings(
                p.getInt("theme", it.theme), p.getBoolean("background", it.background), p.getBoolean("alerts", it.alerts),
                p.getBoolean("voice", it.voice), p.getBoolean("dropAlert", it.dropAlert), p.getFloat("price", it.price),
                p.getString("currency", null) ?: localCurrency(), p.getBoolean("lanView", it.lanView), p.photos, p.getBoolean("wallpaper", it.wallpaper),
                p.getBoolean("updates", it.updates),
            )
        }
    }
}
