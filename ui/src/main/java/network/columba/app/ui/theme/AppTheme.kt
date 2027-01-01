package network.columba.app.ui.theme

import androidx.annotation.StringRes
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import network.columba.app.ui.R

/**
 * Sealed interface for app themes.
 * Supports both preset themes and user-created custom themes.
 */
sealed interface AppTheme {
    // Preset themes expose @StringRes label ids (PresetTheme.displayNameRes /
    // descriptionRes); user-created themes carry user-entered text directly.

    /**
     * Get the color scheme for this theme.
     * @param isDarkTheme Whether to use dark or light variant
     * @return ColorScheme for Material 3
     */
    fun getColorScheme(isDarkTheme: Boolean): ColorScheme

    /**
     * Get preview colors for this theme (used in UI).
     * Returns triple of (primary, secondary, tertiary) colors.
     */
    fun getPreviewColors(isDarkTheme: Boolean): Triple<Color, Color, Color>

    /**
     * Get a unique identifier for this theme (for persistence)
     */
    fun getIdentifier(): String
}

/**
 * Preset built-in themes.
 * These are the 6 pre-configured themes that ship with the app.
 */
enum class PresetTheme(
    @StringRes val displayNameRes: Int,
    @StringRes val descriptionRes: Int,
) : AppTheme {
    SPINIFEX(
        displayNameRes = R.string.preset_theme_spinifex_label,
        descriptionRes = R.string.preset_theme_spinifex_desc,
    ),
    VIBRANT(
        displayNameRes = R.string.preset_theme_vibrant_label,
        descriptionRes = R.string.preset_theme_vibrant_desc,
    ),
    OCEAN(
        displayNameRes = R.string.preset_theme_ocean_label,
        descriptionRes = R.string.preset_theme_ocean_desc,
    ),
    FOREST(
        displayNameRes = R.string.preset_theme_forest_label,
        descriptionRes = R.string.preset_theme_forest_desc,
    ),
    SUNSET(
        displayNameRes = R.string.preset_theme_sunset_label,
        descriptionRes = R.string.preset_theme_sunset_desc,
    ),
    MONOCHROME(
        displayNameRes = R.string.preset_theme_monochrome_label,
        descriptionRes = R.string.preset_theme_monochrome_desc,
    ),
    OLED_BLACK(
        displayNameRes = R.string.preset_theme_oled_black_label,
        descriptionRes = R.string.preset_theme_oled_black_desc,
    ),
    ;

    override fun getColorScheme(isDarkTheme: Boolean): ColorScheme {
        return when (this) {
            SPINIFEX -> if (isDarkTheme) spinifexDarkScheme else spinifexLightScheme
            VIBRANT -> if (isDarkTheme) vibrantDarkScheme else vibrantLightScheme
            MONOCHROME -> if (isDarkTheme) blackWhite.dark else blackWhite.light
            OLED_BLACK -> if (isDarkTheme) blackYellow.dark else blackYellow.light
            OCEAN -> if (isDarkTheme) coast.dark else coast.light
            SUNSET -> if (isDarkTheme) desert.dark else desert.light
            FOREST -> if (isDarkTheme) bush.dark else bush.light
        }
    }

    override fun getPreviewColors(isDarkTheme: Boolean): Triple<Color, Color, Color> {
        val scheme = getColorScheme(isDarkTheme)
        return when (this) {
            SPINIFEX -> Triple(SpinifexGold, SpinifexOchre, SpinifexStar)
            VIBRANT ->
                if (isDarkTheme) {
                    Triple(Purple80, PurpleGrey80, Pink80)
                } else {
                    Triple(Purple40, PurpleGrey40, Pink40)
                }
            else -> Triple(scheme.primary, scheme.secondaryContainer, scheme.surfaceVariant)
        }
    }

    override fun getIdentifier(): String = "preset:${this.name}"
}

/**
 * User-created custom theme.
 * Stores full Material 3 color schemes for both light and dark modes.
 *
 * @Immutable enables Compose skippability optimizations for better performance.
 */
@androidx.compose.runtime.Immutable
data class CustomTheme(
    val id: Long,
    val displayName: String,
    val description: String,
    val lightColorScheme: ColorScheme,
    val darkColorScheme: ColorScheme,
    // If duplicated from a preset
    val baseTheme: PresetTheme? = null,
) : AppTheme {
    override fun getColorScheme(isDarkTheme: Boolean): ColorScheme {
        return if (isDarkTheme) darkColorScheme else lightColorScheme
    }

    override fun getPreviewColors(isDarkTheme: Boolean): Triple<Color, Color, Color> {
        val scheme = getColorScheme(isDarkTheme)
        return Triple(scheme.primary, scheme.secondary, scheme.tertiary)
    }

    override fun getIdentifier(): String = "custom:$id"
}

// Vibrant theme (current/default)
private val vibrantDarkScheme =
    darkColorScheme(
        primary = Purple80,
        onPrimary = VibrantOnPrimary80,
        primaryContainer = VibrantContainer80,
        onPrimaryContainer = VibrantOnContainer80,
        secondary = PurpleGrey80,
        onSecondary = VibrantOnSecondary80,
        tertiary = Pink80,
        onTertiary = VibrantOnTertiary80,
        surfaceVariant = VibrantSurface80,
        outline = VibrantOutline80,
        outlineVariant = VibrantOutline80,
    )

private val vibrantLightScheme =
    lightColorScheme(
        primary = Purple40,
        onPrimary = Color.White,
        primaryContainer = VibrantContainer40,
        onPrimaryContainer = VibrantOnContainer40,
        secondary = PurpleGrey40,
        onSecondary = Color.White,
        tertiary = Pink40,
        onTertiary = Color.White,
        surfaceVariant = VibrantSurface40,
        outline = VibrantOutline40,
        outlineVariant = VibrantOutline40,
    )

// Warrigal's own theme: gold and ochre on black.
private val SpinifexGold = Color(0xFFC29A52)
private val SpinifexOchre = Color(0xFFD96C34)
private val SpinifexStar = Color(0xFFE6F0FF)
private val SpinifexText = Color(0xFFF2E8DC)
private val SpinifexMuted = Color(0xFFCFC5A4)
private val SpinifexCard = Color(0xFF1C1708)
private val SpinifexBar = Color(0xFF110E04)
private val SpinifexLine = Color(0xFF3D3210)

private val spinifexDarkScheme =
    darkColorScheme(
        primary = SpinifexGold,
        onPrimary = Color.Black,
        primaryContainer = SpinifexLine,
        onPrimaryContainer = SpinifexText,
        secondary = SpinifexOchre,
        onSecondary = Color.Black,
        // Selected buttons and tabs are gold with black on them.
        secondaryContainer = SpinifexGold,
        onSecondaryContainer = Color.Black,
        tertiary = SpinifexStar,
        onTertiary = Color.Black,
        background = Color.Black,
        onBackground = SpinifexText,
        surface = Color.Black,
        onSurface = SpinifexText,
        surfaceVariant = SpinifexCard,
        onSurfaceVariant = SpinifexMuted,
        surfaceContainerLowest = Color.Black,
        surfaceContainerLow = SpinifexBar,
        surfaceContainer = SpinifexBar,
        surfaceContainerHigh = SpinifexCard,
        surfaceContainerHighest = SpinifexCard,
        outline = Color(0xFF8A7A45),
        outlineVariant = SpinifexLine,
    )

private val spinifexLightScheme =
    lightColorScheme(
        primary = Color(0xFF7A5600),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFFFDF9E),
        onPrimaryContainer = Color(0xFF261900),
        secondary = Color(0xFF9A4214),
        onSecondary = Color.White,
        tertiary = Color(0xFF41617F),
        onTertiary = Color.White,
        background = Color(0xFFFFF8F0),
        onBackground = Color(0xFF1F1B13),
        surface = Color(0xFFFFF8F0),
        onSurface = Color(0xFF1F1B13),
        surfaceVariant = Color(0xFFEFE1C8),
        onSurfaceVariant = Color(0xFF4F4630),
        outline = Color(0xFF817660),
        outlineVariant = Color(0xFFD3C5A8),
    )

private class ThemePair(
    val dark: ColorScheme,
    val light: ColorScheme,
)

/**
 * One Warrigal scheme from the values shared with the desktop app, in this order: accent, text on
 * accent, background, card, bars, lines, text, quiet text, selected.
 */
private fun palette(
    base: ColorScheme,
    values: LongArray,
): ColorScheme {
    val (accent, onAccent, background, card, bars) = values.map { Color(it) }
    val (lines, text, quiet, selected) = values.drop(5).map { Color(it) }
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = selected,
        onPrimaryContainer = text,
        inversePrimary = accent,
        secondary = accent,
        onSecondary = onAccent,
        secondaryContainer = selected,
        onSecondaryContainer = text,
        tertiary = text,
        onTertiary = background,
        background = background,
        onBackground = text,
        surface = background,
        onSurface = text,
        surfaceVariant = card,
        onSurfaceVariant = quiet,
        surfaceTint = accent,
        surfaceContainerLowest = background,
        surfaceContainerLow = bars,
        surfaceContainer = bars,
        surfaceContainerHigh = card,
        surfaceContainerHighest = card,
        outline = quiet,
        outlineVariant = lines,
    )
}

private fun pair(
    dark: LongArray,
    light: LongArray,
) = ThemePair(palette(darkColorScheme(), dark), palette(lightColorScheme(), light))

private val blackWhite =
    pair(
        longArrayOf(0xFFFFFFFF, 0xFF000000, 0xFF000000, 0xFF121212, 0xFF0A0A0A, 0xFF2E2E2E, 0xFFFFFFFF, 0xFFB4B4B4, 0xFF2A2A2A),
        longArrayOf(0xFF000000, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFF3F3F3, 0xFFFAFAFA, 0xFFD6D6D6, 0xFF000000, 0xFF545454, 0xFFE8E8E8),
    )

private val blackYellow =
    pair(
        longArrayOf(0xFFF2CC0C, 0xFF000000, 0xFF000000, 0xFF121212, 0xFF0A0A0A, 0xFF2E2E2E, 0xFFFFFFFF, 0xFFBDBDBD, 0xFF33290A),
        longArrayOf(0xFF7D6600, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFF4F4F4, 0xFFFAFAFA, 0xFFD6D6D6, 0xFF000000, 0xFF545454, 0xFFFBEB8F),
    )

private val coast =
    pair(
        longArrayOf(0xFF5FC4C9, 0xFF00181B, 0xFF04141A, 0xFF0B252E, 0xFF071C24, 0xFF1E4450, 0xFFEEF6F4, 0xFFA7C4C4, 0xFF3A3222),
        longArrayOf(0xFF0B6670, 0xFFFFFFFF, 0xFFF8F3E8, 0xFFEFE6D3, 0xFFF3ECDD, 0xFFD5C7A6, 0xFF10282E, 0xFF49615F, 0xFFE6D3AC),
    )

private val desert =
    pair(
        longArrayOf(0xFFE4894A, 0xFF1E0B02, 0xFF160A05, 0xFF2A150C, 0xFF200F08, 0xFF54291A, 0xFFF7E6D6, 0xFFCFAB94, 0xFF43220F),
        longArrayOf(0xFFA8431C, 0xFFFFFFFF, 0xFFFCF2E6, 0xFFF5E3CF, 0xFFF9EBDA, 0xFFDDC0A0, 0xFF33180B, 0xFF73513D, 0xFFEFD0AE),
    )

private val bush =
    pair(
        longArrayOf(0xFF9DC59B, 0xFF0A1C0D, 0xFF09110B, 0xFF152218, 0xFF0F1A12, 0xFF2D4533, 0xFFEEF0E0, 0xFFB3BFA6, 0xFF3B3A17),
        longArrayOf(0xFF3F6B47, 0xFFFFFFFF, 0xFFF4F5EA, 0xFFE8EBD9, 0xFFEEF0E2, 0xFFC8CDAE, 0xFF17261A, 0xFF55644F, 0xFFE9DF97),
    )

/** Colours that tell the Warrigal themes apart from Columba's own, which is left as it was. */
private val warrigalSchemes: List<ColorScheme> by lazy {
    listOf(spinifexDarkScheme, spinifexLightScheme) +
        listOf(blackWhite, blackYellow, coast, desert, bush).flatMap { listOf(it.dark, it.light) }
}

private val ColorScheme.isWarrigal: Boolean
    get() = warrigalSchemes.any { it.primary == primary && it.background == background }

/** Screen headers: Warrigal's are the bar colour; other themes use their primary container. */
internal val ColorScheme.header: Color
    get() = if (isWarrigal) surfaceContainer else primaryContainer

/** Round action buttons: Warrigal's are the accent; other themes keep their primary container. */
val ColorScheme.actionContainer: Color
    get() = if (isWarrigal) primary else primaryContainer

val ColorScheme.onActionContainer: Color
    get() = if (isWarrigal) onPrimary else onPrimaryContainer

/** The colours inside a message you sent: the accent, with everything on it in the on-accent colour. */
fun ColorScheme.forSentBubble(): ColorScheme =
    if (!isWarrigal) {
        this
    } else {
        copy(
            primary = onPrimary,
            onPrimary = primary,
            primaryContainer = primary,
            onPrimaryContainer = onPrimary,
            secondary = onPrimary,
            onSurface = onPrimary,
            onSurfaceVariant = onPrimary,
            surfaceContainerHigh = onPrimary.copy(alpha = 0.13f),
            surfaceContainerHighest = onPrimary.copy(alpha = 0.13f),
            outline = onPrimary.copy(alpha = 0.6f),
        )
    }
