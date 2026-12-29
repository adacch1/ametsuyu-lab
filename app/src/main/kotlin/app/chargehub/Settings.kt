package app.chargehub

import android.content.SharedPreferences
import java.util.Currency
import java.util.Locale

/** Whether the app shows photos of the products, and not drawings. The photos belong to the makers, so only a build that has them offers the choice. */
val SharedPreferences.photos get() = BuildConfig.PHOTOS && getBoolean("photos", true)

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
    val photos: Boolean = BuildConfig.PHOTOS,
    /** Takes the colors from the wallpaper, and not from Ametsuyu. */
    val wallpaper: Boolean = false,
) {
    fun save(prefs: SharedPreferences) = prefs.edit()
        .putInt("theme", theme).putBoolean("background", background).putBoolean("alerts", alerts)
        .putBoolean("voice", voice).putBoolean("dropAlert", dropAlert).putFloat("price", price)
        .putString("currency", currency).putBoolean("lanView", lanView).putBoolean("photos", photos).putBoolean("wallpaper", wallpaper).apply()

    companion object {
        private fun localCurrency() = runCatching { Currency.getInstance(Locale.getDefault()).currencyCode }.getOrNull().orEmpty()

        fun load(p: SharedPreferences) = Settings().let {
            Settings(
                p.getInt("theme", it.theme), p.getBoolean("background", it.background), p.getBoolean("alerts", it.alerts),
                p.getBoolean("voice", it.voice), p.getBoolean("dropAlert", it.dropAlert), p.getFloat("price", it.price),
                p.getString("currency", null) ?: localCurrency(), p.getBoolean("lanView", it.lanView), p.photos, p.getBoolean("wallpaper", it.wallpaper),
            )
        }
    }
}
