package com.pocketllm.api.ui.theme

import android.os.Build
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketllm.api.data.UiStyle
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.defaultTextStyles
import top.yukonga.miuix.kmp.theme.darkColorScheme as miuixDarkColors
import top.yukonga.miuix.kmp.theme.lightColorScheme as miuixLightColors

internal val LocalUiStyle = staticCompositionLocalOf { UiStyle.MATERIAL }

private class StyleDefaults(
    val material: ColorScheme,
    val miuix: ColorScheme,
    val platformScroll: OverscrollFactory?,
    val miuixScroll: OverscrollFactory?,
)

private val LocalStyles = staticCompositionLocalOf<StyleDefaults> { error("Missing PocketLlmTheme") }

/** Share wallpaper accents across styles, keeping the two sets of surfaces independent. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PocketLlmTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    style: UiStyle = UiStyle.MATERIAL,
    content: @Composable () -> Unit,
) {
    val colorScheme: ColorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            remember(context, LocalConfiguration.current, darkTheme) {
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
        }

        darkTheme -> PocketDarkColorScheme
        else -> PocketLightColorScheme
    }

    val neutral = remember(darkTheme) { if (darkTheme) miuixDarkColors() else miuixLightColors() }
    val miuixScheme = remember(colorScheme, neutral) {
        colorScheme.copy(
            surface = neutral.surfaceVariant,
            onSurface = neutral.onSurface,
            surfaceContainerLowest = neutral.surfaceContainer,
            surfaceContainerLow = neutral.secondaryVariant,
            surfaceContainer = neutral.surface,
            surfaceContainerHigh = neutral.surfaceContainerHigh,
            surfaceContainerHighest = neutral.surfaceContainerHighest,
            surfaceVariant = neutral.secondaryVariant,
            outlineVariant = neutral.dividerLine,
        )
    }
    val miuix = remember(colorScheme, neutral) {
        neutral.copy(
            primary = colorScheme.primary,
            onPrimary = colorScheme.onPrimary,
            disabledPrimary = colorScheme.primary.copy(alpha = 0.38f),
            onSurfaceVariantSummary = colorScheme.onSurfaceVariant,
            onSurfaceVariantActions = colorScheme.onSurfaceVariant,
            surfaceContainerHigh = colorScheme.primaryContainer,
        )
    }
    val platformScroll = LocalOverscrollFactory.current
    MiuixTheme(colors = miuix, textStyles = remember { defaultTextStyles(body2 = PocketTypography.labelMedium) }) {
        val miuixScroll = LocalOverscrollFactory.current
        val defaults = remember(colorScheme, miuixScheme, platformScroll, miuixScroll) {
            StyleDefaults(colorScheme, miuixScheme, platformScroll, miuixScroll)
        }
        CompositionLocalProvider(LocalStyles provides defaults, LocalSquircleEnabled provides false) {
            PocketScreenStyle(style, content)
        }
    }
}

/** A fixed composition tree keeps scroll positions and local edits intact during live switches. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PocketScreenStyle(style: UiStyle, content: @Composable () -> Unit) {
    val defaults = LocalStyles.current
    val miuix = style == UiStyle.MIUIX
    CompositionLocalProvider(
        LocalUiStyle provides style,
        LocalOverscrollFactory provides if (miuix) defaults.miuixScroll else defaults.platformScroll,
    ) {
        MaterialExpressiveTheme(
            colorScheme = if (miuix) defaults.miuix else defaults.material,
            motionScheme = if (miuix) MotionScheme.standard() else MotionScheme.expressive(),
            shapes = if (miuix) MiuixShapes else PocketShapes,
            typography = if (miuix) MiuixTypography else PocketTypography,
            content = content,
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Brand palette
// ---------------------------------------------------------------------------------------------

/**
 * Named 2026 PocketLLM accent palette. Screens can reach for these when they need a colour that
 * sits outside the tonal roles of [ColorScheme] — for example a cyan "live" glow or an ultraviolet
 * model badge. All values are tuned to meet at least 3:1 against their intended partner surface.
 */
object PocketColors {
    /** Electric cyan — the hero glow of the dark theme. */
    val ElectricCyan: Color = Color(0xFF5CE1FF)

    /** Electric cobalt — the anchor accent of the light theme. */
    val Cobalt: Color = Color(0xFF155BE5)

    /** Ultraviolet / indigo — secondary emphasis and model-family badges. */
    val Ultraviolet: Color = Color(0xFF8E7CFF)

    /** Emerald — healthy / running / low-latency signals. */
    val Emerald: Color = Color(0xFF3DDC97)

    /** Deep carbon — dark theme background. */
    val Carbon: Color = Color(0xFF070B14)

    /** Ink — dark theme surface layer. */
    val Ink: Color = Color(0xFF0E1624)

    /** Porcelain — light theme surface layer. */
    val Porcelain: Color = Color(0xFFF8FAFF)
}

/**
 * Expressive-accent lookup used by the screens. Mirrors [PocketColors] so both names stay in sync.
 */
object PocketAccent {
    val ElectricCyan: Color get() = PocketColors.ElectricCyan
    val Cobalt: Color get() = PocketColors.Cobalt
    val Ultraviolet: Color get() = PocketColors.Ultraviolet
    val Emerald: Color get() = PocketColors.Emerald
    val Carbon: Color get() = PocketColors.Carbon
    val Ink: Color get() = PocketColors.Ink
    val Porcelain: Color get() = PocketColors.Porcelain
}

// ---------------------------------------------------------------------------------------------
// Colour schemes
// ---------------------------------------------------------------------------------------------

/**
 * Dark scheme: electric cyan / cobalt / ultraviolet / emerald on deep carbon and ink.
 */
val PocketDarkColorScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFF66E3FF),
    onPrimary = Color(0xFF003545),
    primaryContainer = Color(0xFF004E63),
    onPrimaryContainer = Color(0xFFB8F1FF),
    inversePrimary = Color(0xFF00677F),

    secondary = Color(0xFFB9A4FF),
    onSecondary = Color(0xFF261A52),
    secondaryContainer = Color(0xFF3D2C7A),
    onSecondaryContainer = Color(0xFFE8DEFF),

    tertiary = Color(0xFF57E7BE),
    onTertiary = Color(0xFF00382C),
    tertiaryContainer = Color(0xFF00513F),
    onTertiaryContainer = Color(0xFFB1FFE0),

    background = Color(0xFF070B14),
    onBackground = Color(0xFFE5EEFA),
    surface = Color(0xFF080D18),
    onSurface = Color(0xFFE5EEFA),
    surfaceVariant = Color(0xFF172235),
    onSurfaceVariant = Color(0xFFAFC1D8),
    surfaceTint = Color(0xFF66E3FF),

    inverseSurface = Color(0xFFE5EEFA),
    inverseOnSurface = Color(0xFF101A29),

    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),

    outline = Color(0xFF5A6D86),
    outlineVariant = Color(0xFF25344A),
    scrim = Color(0xFF000000),

    surfaceBright = Color(0xFF1E2B40),
    surfaceDim = Color(0xFF060A12),
    surfaceContainerLowest = Color(0xFF05080F),
    surfaceContainerLow = Color(0xFF0B111D),
    surfaceContainer = Color(0xFF0E1624),
    surfaceContainerHigh = Color(0xFF141E2E),
    surfaceContainerHighest = Color(0xFF1B2839),
)

/**
 * Light scheme: crisp luminous porcelain with cobalt, teal and violet accents.
 */
val PocketLightColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF155BE5),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD9E5FF),
    onPrimaryContainer = Color(0xFF00275F),
    inversePrimary = Color(0xFF91C2FF),

    secondary = Color(0xFF5C43C9),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE9DEFF),
    onSecondaryContainer = Color(0xFF25136B),

    tertiary = Color(0xFF007A67),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFAFF5E4),
    onTertiaryContainer = Color(0xFF00382E),

    background = Color(0xFFF6F9FF),
    onBackground = Color(0xFF0F1A28),
    surface = Color(0xFFFAFCFF),
    onSurface = Color(0xFF0F1A28),
    surfaceVariant = Color(0xFFE3EAF5),
    onSurfaceVariant = Color(0xFF465568),
    surfaceTint = Color(0xFF155BE5),

    inverseSurface = Color(0xFF122030),
    inverseOnSurface = Color(0xFFECF2FB),

    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),

    outline = Color(0xFF77859A),
    outlineVariant = Color(0xFFC3CDDB),
    scrim = Color(0xFF000000),

    surfaceBright = Color(0xFFFAFCFF),
    surfaceDim = Color(0xFFD6DDE8),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F5FC),
    surfaceContainer = Color(0xFFEFF2F8),
    surfaceContainerHigh = Color(0xFFE5EBF4),
    surfaceContainerHighest = Color(0xFFDFE6F0),
)

// ---------------------------------------------------------------------------------------------
// Shape scale (M3E expressive rounding)
// ---------------------------------------------------------------------------------------------

/**
 * Expressive corner scale: generous, softly rounded cards and hero surfaces that still keep
 * compact controls legible. `extraSmall` 10 dp → `extraLarge` 36 dp.
 */
val PocketShapes: Shapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(36.dp),
)

private val MiuixShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp),
)

// ---------------------------------------------------------------------------------------------
// Typography
// ---------------------------------------------------------------------------------------------

/** Single font ramp for the whole app; Korean glyphs fall back to the platform's Noto Sans CJK. */
private val PocketSans: FontFamily = FontFamily.SansSerif

private val BaseTypography: Typography = Typography()

/** Bold, tight-tracked display metrics — hero numerals and first-run headlines. */
private val PocketDisplayLarge: TextStyle = BaseTypography.displayLarge.copy(
    fontFamily = PocketSans,
    fontWeight = FontWeight.Black,
    fontSize = 60.sp,
    lineHeight = 64.sp,
    letterSpacing = (-1.8).sp,
)

private val PocketDisplayMedium: TextStyle = BaseTypography.displayMedium.copy(
    fontFamily = PocketSans,
    fontWeight = FontWeight.ExtraBold,
    fontSize = 50.sp,
    lineHeight = 55.sp,
    letterSpacing = (-1.4).sp,
)

private val PocketDisplaySmall: TextStyle = BaseTypography.displaySmall.copy(
    fontFamily = PocketSans,
    fontWeight = FontWeight.ExtraBold,
    fontSize = 42.sp,
    lineHeight = 47.sp,
    letterSpacing = (-1.0).sp,
)

private val PocketHeadlineLarge: TextStyle = BaseTypography.headlineLarge.copy(
    fontFamily = PocketSans,
    fontWeight = FontWeight.Bold,
    fontSize = 32.sp,
    lineHeight = 39.sp,
    letterSpacing = (-0.8).sp,
)

private val PocketHeadlineMedium: TextStyle = BaseTypography.headlineMedium.copy(
    fontFamily = PocketSans,
    fontWeight = FontWeight.Bold,
    fontSize = 29.sp,
    lineHeight = 35.sp,
    letterSpacing = (-0.45).sp,
)

private val PocketHeadlineSmall: TextStyle = BaseTypography.headlineSmall.copy(
    fontFamily = PocketSans,
    fontWeight = FontWeight.Bold,
    fontSize = 24.sp,
    lineHeight = 31.sp,
    letterSpacing = (-0.25).sp,
)

private val PocketTitleLarge: TextStyle = BaseTypography.titleLarge.copy(
    fontFamily = PocketSans,
    fontWeight = FontWeight.Bold,
    fontSize = 22.sp,
    lineHeight = 29.sp,
    letterSpacing = (-0.1).sp,
)

private val PocketTitleMedium: TextStyle = BaseTypography.titleMedium.copy(
    fontFamily = PocketSans,
    fontWeight = FontWeight.SemiBold,
    fontSize = 17.sp,
    lineHeight = 25.sp,
    letterSpacing = 0.sp,
)

private val PocketTitleSmall: TextStyle = BaseTypography.titleSmall.copy(
    fontFamily = PocketSans,
    fontWeight = FontWeight.SemiBold,
    fontSize = 15.sp,
    lineHeight = 22.sp,
    letterSpacing = 0.1.sp,
)

/** Korean-friendly body line boxes: 1.5–1.6× the font size keeps Hangul syllable blocks airy. */
private val PocketBodyLarge: TextStyle = BaseTypography.bodyLarge.copy(
    fontFamily = PocketSans,
    fontWeight = FontWeight.Normal,
    fontSize = 16.sp,
    lineHeight = 25.sp,
    letterSpacing = 0.1.sp,
)

private val PocketBodyMedium: TextStyle = BaseTypography.bodyMedium.copy(
    fontFamily = PocketSans,
    fontWeight = FontWeight.Normal,
    fontSize = 14.sp,
    lineHeight = 21.sp,
    letterSpacing = 0.15.sp,
)

private val PocketBodySmall: TextStyle = BaseTypography.bodySmall.copy(
    fontFamily = PocketSans,
    fontWeight = FontWeight.Normal,
    fontSize = 12.sp,
    lineHeight = 18.sp,
    letterSpacing = 0.2.sp,
)

private val PocketLabelLarge: TextStyle = BaseTypography.labelLarge.copy(
    fontFamily = PocketSans,
    fontWeight = FontWeight.SemiBold,
    fontSize = 15.sp,
    lineHeight = 21.sp,
    letterSpacing = 0.1.sp,
)

private val PocketLabelMedium: TextStyle = BaseTypography.labelMedium.copy(
    fontFamily = PocketSans,
    fontWeight = FontWeight.SemiBold,
    fontSize = 13.sp,
    lineHeight = 18.sp,
    letterSpacing = 0.2.sp,
)

private val PocketLabelSmall: TextStyle = BaseTypography.labelSmall.copy(
    fontFamily = PocketSans,
    fontWeight = FontWeight.Medium,
    fontSize = 11.sp,
    lineHeight = 16.sp,
    letterSpacing = 0.5.sp,
)

/**
 * PocketLLM's type scale. Display and headline styles are bold and tightly tracked for the
 * 2026 M3E voice; body styles carry generous Korean-friendly line heights; [emphasized] variants
 * are set up for M3E's emphasized components (buttons, selected chips, hero labels).
 */
val PocketTypography: Typography = Typography(
    displayLarge = PocketDisplayLarge,
    displayMedium = PocketDisplayMedium,
    displaySmall = PocketDisplaySmall,
    headlineLarge = PocketHeadlineLarge,
    headlineMedium = PocketHeadlineMedium,
    headlineSmall = PocketHeadlineSmall,
    titleLarge = PocketTitleLarge,
    titleMedium = PocketTitleMedium,
    titleSmall = PocketTitleSmall,
    bodyLarge = PocketBodyLarge,
    bodyMedium = PocketBodyMedium,
    bodySmall = PocketBodySmall,
    labelLarge = PocketLabelLarge,
    labelMedium = PocketLabelMedium,
    labelSmall = PocketLabelSmall,

    displayLargeEmphasized = PocketDisplayLarge,
    displayMediumEmphasized = PocketDisplayMedium,
    displaySmallEmphasized = PocketDisplaySmall,
    headlineLargeEmphasized = PocketHeadlineLarge,
    headlineMediumEmphasized = PocketHeadlineMedium,
    headlineSmallEmphasized = PocketHeadlineSmall,
    titleLargeEmphasized = PocketTitleLarge,
    titleMediumEmphasized = PocketTitleMedium.copy(fontWeight = FontWeight.Bold),
    titleSmallEmphasized = PocketTitleSmall.copy(fontWeight = FontWeight.Bold),
    bodyLargeEmphasized = PocketBodyLarge.copy(fontWeight = FontWeight.Medium),
    bodyMediumEmphasized = PocketBodyMedium.copy(fontWeight = FontWeight.Medium),
    bodySmallEmphasized = PocketBodySmall.copy(fontWeight = FontWeight.Medium),
    labelLargeEmphasized = PocketLabelLarge.copy(fontWeight = FontWeight.Bold),
    labelMediumEmphasized = PocketLabelMedium.copy(fontWeight = FontWeight.Bold),
    labelSmallEmphasized = PocketLabelSmall.copy(fontWeight = FontWeight.SemiBold),
)

private val MiuixTypography = PocketTypography.copy(
    headlineLarge = PocketHeadlineLarge.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.sp),
    headlineMedium = PocketHeadlineMedium.copy(fontWeight = FontWeight.Medium),
    headlineSmall = PocketHeadlineSmall.copy(fontWeight = FontWeight.Medium),
    titleLarge = PocketTitleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = PocketTitleMedium.copy(fontWeight = FontWeight.Medium),
    titleSmall = PocketTitleSmall.copy(fontWeight = FontWeight.Medium),
)

// ---------------------------------------------------------------------------------------------
// Technical text styles
// ---------------------------------------------------------------------------------------------

/**
 * Monospace style for tok/s, latency, server URLs, endpoints and code snippets. Tabular digits
 * keep live-updating metrics from jittering; the slashed zero disambiguates IDs and digests.
 */
val PocketMonoStyle: TextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Medium,
    fontSize = 13.sp,
    lineHeight = 20.sp,
    letterSpacing = 0.sp,
    fontFeatureSettings = "tnum, zero",
)

/**
 * Tabular display style for metric values in [ExpressiveMetricTile]-style cards. Uses the
 * expressive headline metrics with fixed-width digits so numbers tick smoothly while streaming.
 */
val PocketMetricStyle: TextStyle = PocketTitleLarge.copy(
    fontSize = 19.sp,
    lineHeight = 24.sp,
    fontWeight = FontWeight.ExtraBold,
    letterSpacing = (-0.25).sp,
    fontFeatureSettings = "tnum",
)
