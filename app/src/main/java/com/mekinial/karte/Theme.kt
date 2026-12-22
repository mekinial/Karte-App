package com.mekinial.karte

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Karte's look: road-sign green for "together" and the main actions, amber for "watch the gap",
 * red for "someone's cut off", on calm asphalt greys. Dark mode follows the phone, because a lot of
 * meets happen at night. The convoy colours mean the same thing on every screen, phone and car.
 */
object Brand {
    val Green = Color(0xFF1E7A3C)
    val GreenBright = Color(0xFF5CD68A)
    val Amber = Color(0xFFF2A516)
    val Red = Color(0xFFD93A3A)
    val Blue = Color(0xFF2F6FD6)
    val Asphalt = Color(0xFF111417)
    val AsphaltRaised = Color(0xFF1B1F24)
    val AsphaltHigh = Color(0xFF262B31)
    val Paper = Color(0xFFF6F7F4)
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
    primary = Brand.Green,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCFF0D9),
    onPrimaryContainer = Color(0xFF00391A),
    secondary = Color(0xFF8A5A00),
    onSecondary = Color.White,
    // Selected chips and toggles use the soft green, so amber only ever means "watch the gap".
    secondaryContainer = Color(0xFFCFF0D9),
    onSecondaryContainer = Color(0xFF00391A),
    tertiary = Brand.Blue,
    error = Color(0xFFC62828),
    background = Brand.Paper,
    onBackground = Color(0xFF15181B),
    surface = Brand.Paper,
    onSurface = Color(0xFF15181B),
    surfaceVariant = Color(0xFFE4E8E3),
    onSurfaceVariant = Color(0xFF454B47),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFEEF1ED),
    surfaceContainerHigh = Color(0xFFE8ECE7),
    surfaceContainerHighest = Color(0xFFE1E5E0),
    outline = Color(0xFF8A918C),
    outlineVariant = Color(0xFFD2D8D2),
)

private val DarkColors = darkColorScheme(
    primary = Brand.GreenBright,
    onPrimary = Color(0xFF00391A),
    primaryContainer = Color(0xFF0F5A2B),
    onPrimaryContainer = Color(0xFFCFF0D9),
    secondary = Brand.Amber,
    onSecondary = Color(0xFF2C1A00),
    secondaryContainer = Color(0xFF0F5A2B),
    onSecondaryContainer = Color(0xFFCFF0D9),
    tertiary = Color(0xFF8AB4FF),
    error = Color(0xFFFF8A80),
    background = Brand.Asphalt,
    onBackground = Color(0xFFE8EAE7),
    surface = Brand.Asphalt,
    onSurface = Color(0xFFE8EAE7),
    surfaceVariant = Brand.AsphaltHigh,
    onSurfaceVariant = Color(0xFFB9C0BA),
    surfaceContainerLowest = Color(0xFF0B0D0F),
    surfaceContainerLow = Brand.AsphaltRaised,
    surfaceContainer = Brand.AsphaltRaised,
    surfaceContainerHigh = Brand.AsphaltHigh,
    surfaceContainerHighest = Color(0xFF30363D),
    outline = Color(0xFF7D857F),
    outlineVariant = Color(0xFF353B41),
)

private val base = Typography()
private val KarteType = base.copy(
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
)

@Composable
fun KarteTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    androidx.compose.runtime.CompositionLocalProvider(LocalSignals provides if (dark) DarkSignals else LightSignals) {
        MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, typography = KarteType, content = content)
    }
}

/** Shortcut for the fixed-meaning colours. */
val signals: SignalColors
    @Composable get() = LocalSignals.current
