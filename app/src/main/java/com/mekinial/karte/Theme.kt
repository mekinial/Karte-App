package com.mekinial.karte

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Karte's look, Deep Pine: pine and ivory, quiet surfaces, hairlines instead of shadows (docs/DESIGN.md).
 * Colour is kept for the convoy: green "together", amber "watch the gap", red "someone's cut off", blue
 * you. They mean the same on every screen, phone and car. Dark mode follows the phone, because a lot of
 * meets happen at night.
 */
object Brand {
    /** The main buttons by day, and what is chosen. */
    val Pine = Color(0xFF173D2B)
    /** The same at night. */
    val Ivory = Color(0xFFEDE8D8)
    /** Together. */
    val Green = Color(0xFF1E7A3C)
    val Amber = Color(0xFF9A5B00)
    val Red = Color(0xFFC62828)
    val Blue = Color(0xFF2F6FD6)
    val Paper = Color(0xFFF5F4EE)
    val Ink = Color(0xFF142019)
    val Night = Color(0xFF0A110E)
    val NightRaised = Color(0xFF121B17)
    /** The hairline round panels at night. */
    val NightLine = Color(0xFF27332D)

    /** One corner for what you tap, one for what holds things. */
    val Control = RoundedCornerShape(12.dp)
    val Panel = RoundedCornerShape(20.dp)
}

/** Colours with a fixed meaning: the convoy's state, your answer, warnings. */
@Immutable
data class SignalColors(
    val together: Color,
    val gathering: Color,
    val spread: Color,
    val cutOff: Color,
    val ended: Color,
    val onSignal: Color,
    val warningSurface: Color,
    val onWarningSurface: Color,
    /** Behind small white text ("You're going"): dark enough for 4.5:1 in both modes (5.4:1). */
    val togetherPill: Color,
    /** Behind the white "✓ Maybe": an amber dark enough for white text in both modes (5.5:1). */
    val maybe: Color = Color(0xFF9A5B00),
)

private val LightSignals = SignalColors(
    together = Brand.Green, gathering = Brand.Blue, spread = Color(0xFFB86E00), cutOff = Color(0xFFC62828),
    ended = Color(0xFF5F6368), onSignal = Color.White,
    warningSurface = Color(0xFFFFF1D6), onWarningSurface = Color(0xFF5A3A00),
    togetherPill = Brand.Green,
)

private val DarkSignals = SignalColors(
    // Each gives the white text on it at least 4.5:1.
    together = Color(0xFF1C8442), gathering = Color(0xFF2F6FD6), spread = Color(0xFFC77D0A), cutOff = Color(0xFFD23C3C),
    ended = Color(0xFF4A4F55), onSignal = Color.White,
    warningSurface = Color(0xFF3A2C0F), onWarningSurface = Color(0xFFFFD98A),
    togetherPill = Brand.Green,
)

val LocalSignals = staticCompositionLocalOf { LightSignals }

private val LightColors = lightColorScheme(
    primary = Brand.Pine,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE2E8DD),
    onPrimaryContainer = Brand.Pine,
    secondary = Color(0xFF56615A),
    onSecondary = Color.White,
    // Selected chips and toggles are pine too, so amber only ever means "watch the gap".
    secondaryContainer = Color(0xFFE2E8DD),
    onSecondaryContainer = Brand.Pine,
    tertiary = Color(0xFF3D5A5E),
    tertiaryContainer = Color(0xFFDFE7E6),
    onTertiaryContainer = Color(0xFF1C3034),
    error = Brand.Red,
    background = Brand.Paper,
    onBackground = Brand.Ink,
    surface = Brand.Paper,
    onSurface = Brand.Ink,
    surfaceVariant = Color(0xFFEAEAE1),
    onSurfaceVariant = Color(0xFF56615A),
    surfaceTint = Color.White,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFFBFAF6),
    surfaceContainerHighest = Color(0xFFEAEAE1),
    outline = Color(0xFF8B948C),
    outlineVariant = Color(0xFFDCDDD3),
)

private val DarkColors = darkColorScheme(
    primary = Brand.Ivory,
    onPrimary = Brand.Ink,
    primaryContainer = Color(0xFF22332A),
    onPrimaryContainer = Brand.Ivory,
    secondary = Color(0xFFA2ADA5),
    onSecondary = Brand.Ink,
    secondaryContainer = Color(0xFF22332A),
    onSecondaryContainer = Brand.Ivory,
    tertiary = Color(0xFF9DB3B4),
    tertiaryContainer = Color(0xFF1B2B2D),
    onTertiaryContainer = Color(0xFFD5E2E2),
    error = Color(0xFFFF8A80),
    background = Brand.Night,
    onBackground = Color(0xFFF0F1EA),
    surface = Brand.Night,
    onSurface = Color(0xFFF0F1EA),
    surfaceVariant = Color(0xFF1D2823),
    onSurfaceVariant = Color(0xFFA2ADA5),
    surfaceTint = Brand.NightRaised,
    surfaceContainerLowest = Color(0xFF060B09),
    surfaceContainerLow = Brand.NightRaised,
    surfaceContainer = Brand.NightRaised,
    surfaceContainerHigh = Color(0xFF17221D),
    surfaceContainerHighest = Color(0xFF1D2823),
    outline = Color(0xFF6B776F),
    outlineVariant = Brand.NightLine,
)

/** Instrument Sans, for titles only. What is read while driving stays in the phone's own font ([Glance]). */
private val Titles = FontFamily(Font(R.font.instrument_sans, FontWeight.SemiBold))

private val base = Typography()
private fun TextStyle.title(spacing: Double) =
    copy(fontFamily = Titles, fontWeight = FontWeight.SemiBold, letterSpacing = spacing.em)

private val KarteType = base.copy(
    displaySmall = base.displaySmall.title(-0.02),
    headlineMedium = base.headlineMedium.title(-0.02),
    headlineSmall = base.headlineSmall.title(-0.015),
    titleLarge = base.titleLarge.title(-0.01),
    titleMedium = base.titleMedium.title(0.0).copy(fontSize = 17.sp),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, letterSpacing = 0.sp),
)

/** For the road: the phone's own font, which people already read quickly, with figures that don't jump as they change. */
object Glance {
    val Big = base.headlineSmall.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum")
    val Title = base.titleLarge.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
    val Line = base.titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp, fontFeatureSettings = "tnum")
}

private val KarteShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp), // text fields
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp), // cards
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp), // dialogs
)

@Composable
fun KarteTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    androidx.compose.runtime.CompositionLocalProvider(LocalSignals provides if (dark) DarkSignals else LightSignals) {
        MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, typography = KarteType, shapes = KarteShapes) {
            // Without this, text outside a Surface or Scaffold is black, at night too.
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onBackground,
                content = content,
            )
        }
    }
}

/** Shortcut for the fixed-meaning colours. */
val signals: SignalColors
    @Composable get() = LocalSignals.current
