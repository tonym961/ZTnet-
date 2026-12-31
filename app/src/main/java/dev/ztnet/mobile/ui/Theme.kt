package dev.ztnet.mobile.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ztnet.mobile.R

// I colori scuri sono quelli dell'interfaccia web di ZTNET (daisyUI, tema dark).
private val Dark = darkColorScheme(
    primary = Color(0xFF7480FF),
    onPrimary = Color(0xFF050617),
    primaryContainer = Color(0xFF2C3263),
    onPrimaryContainer = Color(0xFFDFE2FF),
    secondary = Color(0xFF00CDB7),
    onSecondary = Color(0xFF00201C),
    secondaryContainer = Color(0xFF12393A),
    onSecondaryContainer = Color(0xFF9AF0E4),
    tertiary = Color(0xFFFFB441),
    onTertiary = Color(0xFF2B1A00),
    background = Color(0xFF1D232A),
    onBackground = Color(0xFFE6EAF1),
    surface = Color(0xFF1D232A),
    onSurface = Color(0xFFE6EAF1),
    surfaceVariant = Color(0xFF2A323C),
    onSurfaceVariant = Color(0xFFA6ADBB),
    surfaceContainerLowest = Color(0xFF15191E),
    surfaceContainerLow = Color(0xFF191E24),
    surfaceContainer = Color(0xFF191E24),
    surfaceContainerHigh = Color(0xFF222932),
    surfaceContainerHighest = Color(0xFF343E4B),
    error = Color(0xFFFF6B73),
    onError = Color(0xFF2B0508),
    errorContainer = Color(0xFF45212A),
    onErrorContainer = Color(0xFFFFDADC),
    outline = Color(0xFF7D889A),
    outlineVariant = Color(0xFF343E4B),
    inverseSurface = Color(0xFF343E4B),
    inverseOnSurface = Color(0xFFE6EAF1),
)

private val Light = lightColorScheme(
    primary = Color(0xFF4A55D6),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0E3FF),
    onPrimaryContainer = Color(0xFF11185C),
    secondary = Color(0xFF00776B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCDF2EC),
    onSecondaryContainer = Color(0xFF00201C),
    tertiary = Color(0xFF8A5200),
    onTertiary = Color.White,
    background = Color(0xFFF1F3F8),
    onBackground = Color(0xFF1B2129),
    surface = Color(0xFFF1F3F8),
    onSurface = Color(0xFF1B2129),
    surfaceVariant = Color(0xFFE3E7EF),
    onSurfaceVariant = Color(0xFF4A5464),
    surfaceContainerLowest = Color(0xFFE6E9F1),
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFDCE1EA),
    error = Color(0xFFC32835),
    onError = Color.White,
    errorContainer = Color(0xFFFFE0E1),
    onErrorContainer = Color(0xFF5C0A12),
    outline = Color(0xFF727D90),
    outlineVariant = Color(0xFFD5DBE5),
    inverseSurface = Color(0xFF2A323C),
    inverseOnSurface = Color(0xFFE6EAF1),
)

/** Colori con un significato, che Material non ha. */
@Immutable
data class ZtColors(val ztnet: Color, val central: Color, val ok: Color, val onOk: Color, val warn: Color, val inset: Color)

private val DarkZt = ZtColors(
    ztnet = Color(0xFF00CDB7), central = Color(0xFFFFB441), ok = Color(0xFF00B577), onOk = Color(0xFF06130E),
    warn = Color(0xFFFFBE00), inset = Color(0xFF15191E),
)
private val LightZt = ZtColors(
    ztnet = Color(0xFF00776B), central = Color(0xFF8A5200), ok = Color(0xFF0A7A4D), onOk = Color.White,
    warn = Color(0xFF7C5A00), inset = Color(0xFFE6E9F1),
)
private val LocalZt = staticCompositionLocalOf { DarkZt }

val zt: ZtColors
    @Composable @ReadOnlyComposable get() = LocalZt.current

@OptIn(ExperimentalTextApi::class)
private val Inter = FontFamily(
    listOf(400, 500, 600, 700, 800).map {
        Font(R.font.inter, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
    },
)

private val Type = Typography().run {
    fun TextStyle.inter(weight: Int = 400) = copy(fontFamily = Inter, fontWeight = FontWeight(weight), letterSpacing = 0.sp)
    copy(
        displaySmall = displaySmall.inter(800),
        headlineLarge = headlineLarge.inter(800),
        headlineMedium = headlineMedium.inter(800),
        headlineSmall = headlineSmall.inter(700),
        titleLarge = titleLarge.inter(700).copy(fontSize = 20.sp),
        titleMedium = titleMedium.inter(600).copy(fontSize = 17.sp),
        titleSmall = titleSmall.inter(500).copy(fontSize = 15.sp),
        bodyLarge = bodyLarge.inter(),
        bodyMedium = bodyMedium.inter().copy(fontSize = 15.sp),
        bodySmall = bodySmall.inter().copy(fontSize = 13.sp, lineHeight = 18.sp),
        labelLarge = labelLarge.inter(600),
        labelMedium = labelMedium.inter(500).copy(fontSize = 13.sp),
        labelSmall = labelSmall.inter(600).copy(fontSize = 12.sp),
    )
}

// extraSmall è la forma dei campi di testo e dei menu, extraLarge di dialoghi e pannelli dal basso.
private val Rounded = Shapes(
    extraSmall = RoundedCornerShape(20.dp),
    small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(24.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun ZtTheme(dark: Boolean, content: @Composable () -> Unit) = CompositionLocalProvider(LocalZt provides if (dark) DarkZt else LightZt) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, shapes = Rounded, typography = Type, content = content)
}
