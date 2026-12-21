package io.edgepulse.ui.theme

import androidx.compose.foundation.LocalIndication
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.edgepulse.R
import io.edgepulse.model.Quality
import io.edgepulse.ui.components.SoftIndication
import io.edgepulse.ui.components.SquircleShape

/**
 * Colours of the glass material. EdgePulse has one appearance: dark and neutral, white and greys
 * on a near-black ground. Colour is kept for things that carry meaning: the quality of a reading
 * and the record control. Glass here is modelled on the real thing: a clear slab
 * whose presence comes from how it bends what is behind it and how its rim catches light, not
 * from a painted gradient.
 */
@Immutable
data class Palette(
    /** The ground, and the two soft neutral lights laid over it (the names are historical). */
    val background: Color,
    val lightTeal: Color,
    val lightCyan: Color,
    /** The faint body colour of a slab of glass. Uniform: its shape comes from light on its edges. */
    val glass: Color,
    /** Fill of controls resting on a pane. */
    val surfaceRaised: Color,
    /** Light on the rim of the glass: the bright glint facing the light, and the dim rest of the edge. */
    val edgeLight: Color,
    val edgeShade: Color,
    /** Plain hairline, for dividers and control outlines. */
    val outline: Color,
    /** Tint over the blurred backdrop of floating chrome such as the navigation bar. */
    val chromeTint: Color,
    /** Heavier tint for sheets and dialogs, which carry more text. */
    val sheetTint: Color,
    /** The lens that marks the selected item in floating chrome. */
    val lens: Color,
    /** Opaque fallback where blur is unavailable. */
    val sheet: Color,
    val scrim: Color,
    val text: Color,
    val textMuted: Color,
    val accent: Color,
    val accentCyan: Color,
    val onAccent: Color,
    val good: Color,
    val fair: Color,
    val poor: Color,
    val record: Color,
) {
    fun quality(quality: Quality?): Color = when (quality) {
        Quality.GOOD -> good
        Quality.FAIR -> fair
        Quality.POOR -> poor
        null -> accent
    }
}

private val Glass = Palette(
    background = Color(0xFF060708),
    lightTeal = Color(0xFF93A0B4),
    lightCyan = Color(0xFF5C6678),
    glass = Color(0x0DFFFFFF),
    surfaceRaised = Color(0x12FFFFFF),
    edgeLight = Color(0x6BFFFFFF),
    edgeShade = Color(0x1AFFFFFF),
    outline = Color(0x21FFFFFF),
    chromeTint = Color(0x380B0C0E),
    sheetTint = Color(0xF00C0D0F),
    lens = Color(0x1FFFFFFF),
    sheet = Color(0xFF121315),
    scrim = Color(0xFF020203),
    text = Color(0xFFF3F4F5),
    textMuted = Color(0xFF9BA1A8),
    accent = Color(0xFFF3F4F5),
    accentCyan = Color(0xFFF3F4F5),
    onAccent = Color(0xFF0B0C0E),
    good = Color(0xFF5FD39A),
    fair = Color(0xFFE9BE6A),
    poor = Color(0xFFEE8583),
    record = Color(0xFFF2605F),
)

val LocalPalette = staticCompositionLocalOf { Glass }

/** Shorthand for the current palette. */
val palette: Palette
    @Composable get() = LocalPalette.current

/**
 * The app's typeface is Inter, bundled as a variable font so that every weight comes from one
 * file. It is drawn for interfaces, stays clear at small sizes and has true tabular numerals,
 * which suits a screen of readings. Geist Mono is used for things meant to be copied exactly:
 * tokens, commands, logs.
 */
@OptIn(ExperimentalTextApi::class)
private fun face(resource: Int, weight: FontWeight) =
    Font(resource, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))

val Inter = FontFamily(
    face(R.font.inter, FontWeight.Normal), face(R.font.inter, FontWeight.Medium),
    face(R.font.inter, FontWeight.SemiBold), face(R.font.inter, FontWeight.Bold),
)
val GeistMono = FontFamily(face(R.font.geist_mono, FontWeight.Normal), face(R.font.geist_mono, FontWeight.Medium))

/** Numerals that keep their width as values change, so readings do not jitter sideways. */
private const val TABULAR = "tnum"

private fun style(size: Int, line: Int, weight: FontWeight, tracking: Float = 0f) = TextStyle(
    fontFamily = Inter,
    fontSize = size.sp,
    lineHeight = line.sp,
    fontWeight = weight,
    letterSpacing = tracking.em,
)

/**
 * One scale for the whole app. Large sizes are set slightly tight and small ones slightly open,
 * which is how the face reads best at each end.
 */
private val AppTypography = Typography(
    displayLarge = style(48, 54, FontWeight.SemiBold, -0.028f),
    displayMedium = style(40, 46, FontWeight.SemiBold, -0.026f),
    displaySmall = style(34, 40, FontWeight.SemiBold, -0.024f),
    headlineLarge = style(32, 38, FontWeight.SemiBold, -0.024f),
    headlineMedium = style(30, 36, FontWeight.SemiBold, -0.024f),
    headlineSmall = style(24, 30, FontWeight.SemiBold, -0.02f),
    titleLarge = style(20, 26, FontWeight.SemiBold, -0.017f),
    titleMedium = style(16, 22, FontWeight.SemiBold, -0.011f),
    titleSmall = style(14, 20, FontWeight.Medium, -0.006f),
    bodyLarge = style(16, 23, FontWeight.Normal, -0.011f),
    bodyMedium = style(14, 21, FontWeight.Normal, -0.006f),
    bodySmall = style(13, 18, FontWeight.Normal, -0.003f),
    labelLarge = style(15, 20, FontWeight.Medium, -0.009f),
    labelMedium = style(13, 17, FontWeight.Medium, -0.003f),
    labelSmall = style(11, 14, FontWeight.Medium, 0.005f),
)

val ValueStyle = TextStyle(fontFamily = Inter, fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = TABULAR, letterSpacing = (-0.022).em)
val ValueStyleLarge = TextStyle(fontFamily = Inter, fontSize = 38.sp, lineHeight = 42.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = TABULAR, letterSpacing = (-0.026).em)
val NumericStyle = TextStyle(fontFamily = Inter, fontSize = 13.sp, lineHeight = 18.sp, fontFeatureSettings = TABULAR, letterSpacing = (-0.003).em)
val CodeStyle = TextStyle(fontFamily = GeistMono, fontSize = 12.5.sp, lineHeight = 18.sp)

/** Every Material container picks its corner from here, so dialogs, menus and sheets match the rest. */
private val AppShapes = Shapes(
    extraSmall = SquircleShape(9.dp),
    small = SquircleShape(12.dp),
    medium = SquircleShape(16.dp),
    large = SquircleShape(22.dp),
    extraLarge = SquircleShape(30.dp),
)

@Composable
fun EdgePulseTheme(content: @Composable () -> Unit) {
    val p = Glass
    val scheme = darkColorScheme(
        primary = p.accent, onPrimary = p.onAccent,
        primaryContainer = p.accent.copy(alpha = 0.18f), onPrimaryContainer = p.accent,
        secondary = p.accentCyan, onSecondary = p.onAccent,
        secondaryContainer = p.surfaceRaised, onSecondaryContainer = p.text,
        background = p.background, onBackground = p.text,
        surface = p.background, onSurface = p.text,
        surfaceVariant = p.surfaceRaised, onSurfaceVariant = p.textMuted,
        surfaceContainer = p.sheet, surfaceContainerLow = p.sheet, surfaceContainerHigh = p.sheet,
        surfaceContainerHighest = p.sheet, surfaceContainerLowest = p.background,
        outline = p.outline, outlineVariant = p.outline,
        error = p.poor, onError = Color(0xFF2A0A0A),
        scrim = p.scrim,
    )
    CompositionLocalProvider(
        LocalPalette provides p,
        // One press response for every clickable thing, including Material components.
        LocalIndication provides SoftIndication,
    ) {
        MaterialTheme(colorScheme = scheme, typography = AppTypography, shapes = AppShapes, content = content)
    }
}
