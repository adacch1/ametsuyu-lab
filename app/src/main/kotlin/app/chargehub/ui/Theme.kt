@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalTextApi::class)

package app.chargehub.ui

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import app.chargehub.DeviceUi
import app.chargehub.Model
import app.chargehub.R

private val LocalDark = staticCompositionLocalOf { false }

/** Google Sans Flex. [round] goes from 0 to 100, and rounds the ends of the strokes. */
private fun googleSans(weight: Int, round: Float) =
    Font(R.font.google_sans_flex, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.Setting("ROND", round)))

// The heaviest text is semibold: size and space show what is important, not thick strokes.
private val type = Typography(FontFamily(googleSans(400, 0f), googleSans(500, 0f), googleSans(600, 0f))).run {
    // The wide spacing of these styles was made for Roboto.
    copy(bodyLarge = bodyLarge.copy(letterSpacing = 0.15.sp), bodySmall = bodySmall.copy(letterSpacing = 0.1.sp), labelMedium = labelMedium.copy(letterSpacing = 0.1.sp))
}
private val digits = FontFamily(googleSans(350, 100f), googleSans(420, 100f), googleSans(540, 100f), googleSans(560, 100f), googleSans(600, 100f))

/** The style of a number. A large one has thinner strokes, because its size already makes it loud. A [light] one belongs to something that is off. */
fun numeral(size: TextUnit, light: Boolean = false) = TextStyle(
    fontFamily = digits, fontWeight = FontWeight(if (light) 350 else if (size.value >= 120) 420 else if (size.value >= 48) 540 else if (size.value >= 28) 560 else 600),
    fontSize = size, lineHeight = size * 1.1f, letterSpacing = (-0.02).em,
)

// The colors of a rainy day, which all Ametsuyu apps share.
private val DAY = lightColorScheme(
    primary = Color(0xFF3D56BD), onPrimary = Color(0xFFFFFFFF), primaryContainer = Color(0xFFB4CDFF), onPrimaryContainer = Color(0xFF112951), inversePrimary = Color(0xFFA9CDFB),
    secondary = Color(0xFF4F6088), onSecondary = Color(0xFFFFFFFF), secondaryContainer = Color(0xFFDAE6FF), onSecondaryContainer = Color(0xFF1B2C4D),
    tertiary = Color(0xFF6F5AA8), onTertiary = Color(0xFFFFFFFF), tertiaryContainer = Color(0xFFE6DEFF), onTertiaryContainer = Color(0xFF2B1A5A),
    error = Color(0xFFB3324A), onError = Color(0xFFFFFFFF), errorContainer = Color(0xFFFFDADD), onErrorContainer = Color(0xFF5E1120),
    background = Color(0xFFEDF3FF), onBackground = Color(0xFF15182D), surface = Color(0xFFEDF3FF), onSurface = Color(0xFF15182D), surfaceVariant = Color(0xFFD9E6FF), onSurfaceVariant = Color(0xFF48536B),
    surfaceTint = Color(0xFF3D56BD), inverseSurface = Color(0xFF222D43), inverseOnSurface = Color(0xFFF3F5FF), outline = Color(0xFF74809B), outlineVariant = Color(0xFFC0CCE2), scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFCFDFF), surfaceDim = Color(0xFFCFDBF2), surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF5F8FF),
    surfaceContainer = Color(0xFFEDF3FF), surfaceContainerHigh = Color(0xFFE1EBFF), surfaceContainerHighest = Color(0xFFD6E3FF),
)

private val NIGHT = darkColorScheme(
    primary = Color(0xFFA9CDFB), onPrimary = Color(0xFF102B52), primaryContainer = Color(0xFF3E5A8A), onPrimaryContainer = Color(0xFFE1EDFF), inversePrimary = Color(0xFF3D56BD),
    secondary = Color(0xFFB7C6E4), onSecondary = Color(0xFF21304D), secondaryContainer = Color(0xFF34486C), onSecondaryContainer = Color(0xFFD7E3FB),
    tertiary = Color(0xFFC4B5FF), onTertiary = Color(0xFF2D2160), tertiaryContainer = Color(0xFF453A78), onTertiaryContainer = Color(0xFFE6DEFF),
    error = Color(0xFFFF9AA6), onError = Color(0xFF5A1524), errorContainer = Color(0xFF7A2A3A), onErrorContainer = Color(0xFFFFDADD),
    background = Color(0xFF151E2E), onBackground = Color(0xFFF3F5FF), surface = Color(0xFF151E2E), onSurface = Color(0xFFF3F5FF), surfaceVariant = Color(0xFF31425E), onSurfaceVariant = Color(0xFFBECBE1),
    surfaceTint = Color(0xFFA9CDFB), inverseSurface = Color(0xFFEDF3FF), inverseOnSurface = Color(0xFF1B2436), outline = Color(0xFF8795B0), outlineVariant = Color(0xFF3A4A66), scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF202D42), surfaceDim = Color(0xFF111927), surfaceContainerLowest = Color(0xFF0F1622), surfaceContainerLow = Color(0xFF192335),
    surfaceContainer = Color(0xFF151E2E), surfaceContainerHigh = Color(0xFF23324B), surfaceContainerHighest = Color(0xFF2C3D58),
)

private val LocalWallpaper = staticCompositionLocalOf { false }

/** The colors of Ametsuyu. */
fun rainy(dark: Boolean) = if (dark) NIGHT else DAY

fun colorsOf(context: Context, dark: Boolean, wallpaper: Boolean) = when {
    wallpaper -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    else -> rainy(dark)
}

/**
 * Applies the colors of Ametsuyu, or the ones of the [wallpaper]. [theme] 0 follows the system, 1 is light, and 2 is dark. [photos] selects
 * the pictures of the products.
 */
@Composable
fun ChargeHubTheme(theme: Int, photos: Boolean = LocalPhotos.current, wallpaper: Boolean = LocalWallpaper.current, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = isDark(theme)
    val colors = colorsOf(context, dark, wallpaper)
    CompositionLocalProvider(LocalDark provides dark, LocalPhotos provides photos, LocalWallpaper provides wallpaper, LocalTints provides remember(colors, dark) { tints(colors, dark) }) {
        MaterialExpressiveTheme(colors, typography = type, content = content)
    }
}

@Composable
fun isDark(theme: Int) = when (theme) {
    1 -> false
    2 -> true
    else -> isSystemInDarkTheme()
}

/** The page behind the lists. */
val pageColor @Composable get() = MaterialTheme.colorScheme.surfaceContainer

/** The rows and the boxes on the page. */
val boxColor @Composable get() = MaterialTheme.colorScheme.surfaceBright

/**
 * A liquid of the laboratory. The cable, the tile, and the line of a port share one, so the owner sees at a glance what belongs together.
 *
 * [track] is the empty part of a meter. It is close to [fill], so one [ink] is readable on both. [mark] is for lines, cables, and tubes.
 */
@Immutable
class Tint(val track: Color, val fill: Color, val ink: Color, val mark: Color)

/** The four liquids, in the colors after the rain: the sky, a hydrangea, a leaf, and a lantern. The sky is the color of the app itself, or of the wallpaper. */
fun tints(colors: ColorScheme, dark: Boolean): List<Tint> {
    val own = tintsOf(colors, dark)
    if (colors.primary == rainy(dark).primary) return own
    // The others keep their distance from the first one, so no wallpaper gives two ports the same color.
    val (from, to) = listOf(rainy(dark).primary, colors.primary).map { it.hct() }
    fun Color.turned() = hct().let { (hue, chroma, tone) -> Color(ColorUtils.M3HCTToColor((hue + to[0] - from[0] + 360) % 360, minOf(chroma, maxOf(24f, to[1] * 1.5f)), tone)) }
    return own.mapIndexed { i, tint -> if (i == 0) tint else tint.run { Tint(track.turned(), fill.turned(), ink.turned(), mark.turned()) } }
}

private fun Color.hct() = FloatArray(3).also { ColorUtils.colorToM3HCT(toArgb(), it) }

private fun tintsOf(colors: ColorScheme, dark: Boolean) = if (dark) listOf(
    // The two containers of the dark theme are too much alike for a meter.
    Tint(lerp(colors.secondaryContainer, colors.surfaceContainer, 0.45f), colors.primaryContainer, colors.onPrimaryContainer, colors.primary),
    Tint(Color(0xFF2E2946), Color(0xFF564889), Color(0xFFEBE3FF), Color(0xFFCBBAFF)),
    Tint(Color(0xFF1B3934), Color(0xFF256553), Color(0xFFD2F6E8), Color(0xFF84DEC0)),
    Tint(Color(0xFF46260C), Color(0xFFA64E08), Color(0xFFFFEBD6), Color(0xFFFFC180)),
) else listOf(
    Tint(colors.secondaryContainer, colors.primaryContainer, colors.onPrimaryContainer, colors.primary),
    Tint(Color(0xFFEEE7FF), Color(0xFFCDBAFF), Color(0xFF2B1A5A), Color(0xFF7C58CE)),
    Tint(Color(0xFFDAF5EA), Color(0xFF90DBBE), Color(0xFF06372A), Color(0xFF149270)),
    Tint(Color(0xFFFFEFDB), Color(0xFFFFC587), Color(0xFF482700), Color(0xFFD56D0A)),
)

private val LocalTints = compositionLocalOf { emptyList<Tint>() }
private val LocalTint = compositionLocalOf { 0 }

/** A liquid by its number, from 0 to 3. */
@Composable
fun tint(liquid: Int): Tint = LocalTints.current[liquid % 4]

/** Gives everything in [content] that shows power this [liquid]. */
@Composable
fun Tinted(liquid: Int, content: @Composable () -> Unit) = CompositionLocalProvider(LocalTint provides liquid, content = content)

/**
 * The liquid of a port by its [name], because the history also shows devices without a connection. The sky and the hydrangea look the same to some
 * people, so they never belong to ports next to each other. The CUKTECH charger shows C1 in orange and C2 in light blue on its own screen, so its tiles do, too.
 */
fun Model?.liquid(name: String) = when (name) {
    "C1", "Out 1" -> if (this == Model.CUK_BRICK) 3 else 0
    "C2", "Out 2" -> if (this == Model.CUK_BRICK) 0 else 3
    "A" -> 1
    else -> 2
}

fun DeviceUi.liquid(port: Int) = model.liquid(ports[port].label)

/** The tones of power. Whatever has them delivers power, and everything else has the color of the page or a box. */
object Glow {
    private val tint @Composable get() = tint(LocalTint.current)
    val track @Composable get() = tint.track
    val fill @Composable get() = tint.fill
    val ink @Composable get() = tint.ink
    val mark @Composable get() = tint.mark

    /** The background and the text of a value that stands on a tile. */
    val pill @Composable get() = if (LocalDark.current) mark to track else boxColor to ink
}

/** The color of the bar with the tabs, and the color of their names. The bar is darker than a light page and lighter than a dark one, so it stands out from both. */
fun barOf(colors: ColorScheme, dark: Boolean) = (if (dark) colors.secondaryContainer to colors.onSecondaryContainer else colors.inverseSurface to colors.inverseOnSurface).let { (bar, name) -> bar to lerp(bar, name, 0.8f) }

/** The color of the pill that marks the selected tab, and the color of its name. */
fun Tint.chosen(dark: Boolean) = if (dark) mark to track else fill to ink

val barColors @Composable get() = barOf(MaterialTheme.colorScheme, LocalDark.current)
val Tint.chosen @Composable get() = chosen(LocalDark.current)

/** The colors of a switch on something that has a liquid. */
@Composable
fun switchColors() = SwitchDefaults.colors(checkedTrackColor = Glow.mark, checkedThumbColor = if (LocalDark.current) Glow.track else MaterialTheme.colorScheme.onPrimary)

/** Digits of equal width, for values that stand in a column. */
val TextStyle.tabular get() = copy(fontFeatureSettings = "tnum")
