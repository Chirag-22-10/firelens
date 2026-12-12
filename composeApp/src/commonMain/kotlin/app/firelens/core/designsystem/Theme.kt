package app.firelens.core.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.firelens.core.data.ThemeMode

/**
 * FireLens brand: an ember accent on cool "ink" neutrals. Text and interactive colours meet
 * WCAG AA contrast on their surfaces in both themes.
 */
object Brand {
    val Amber = Color(0xFFFFB020)
    val Orange = Color(0xFFFF7A1A)
    val Ember = Color(0xFFF2600C)
    val OrangeDeep = Color(0xFFC2410C)
    val Coral = Color(0xFFF0466E)
    val Ink = Color(0xFF0B0D11)
}

@Immutable
data class ExtendedColors(
    val success: Color,
    val warning: Color,
    val critical: Color,
    val info: Color,
    val chart: List<Color>,
    val skeleton: Color,
    /** Hairline used for card borders and dividers. */
    val hairline: Color,
    /** Background of hero cards; content on it uses [onHero]. */
    val hero: Brush,
    val onHero: Color,
    val dark: Boolean,
)

val LocalExtendedColors = staticCompositionLocalOf {
    ExtendedColors(Color.Green, Color.Yellow, Color.Red, Color.Blue, listOf(Color.Gray), Color.LightGray, Color.LightGray, Brush.linearGradient(listOf(Color.Gray, Color.Gray)), Color.White, false)
}

private val LightColors = lightColorScheme(
    primary = Brand.OrangeDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE9DB),
    onPrimaryContainer = Color(0xFF5A1D00),
    inversePrimary = Color(0xFFFF9A5C),
    secondary = Color(0xFF4F46E5),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE8E7FF),
    onSecondaryContainer = Color(0xFF1E1B6B),
    tertiary = Color(0xFF0F766E),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD2F5F0),
    onTertiaryContainer = Color(0xFF00332E),
    background = Color(0xFFF4F5F7),
    onBackground = Color(0xFF14161A),
    surface = Color(0xFFF4F5F7),
    onSurface = Color(0xFF14161A),
    surfaceVariant = Color(0xFFE9EBEF),
    onSurfaceVariant = Color(0xFF586070),
    surfaceTint = Brand.OrangeDeep,
    inverseSurface = Color(0xFF1C1F25),
    inverseOnSurface = Color(0xFFF1F2F5),
    surfaceBright = Color.White,
    surfaceDim = Color(0xFFE4E6EA),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFF0F2F5),
    surfaceContainerHigh = Color(0xFFEAECF0),
    surfaceContainerHighest = Color(0xFFE3E6EB),
    outline = Color(0xFF8A909C),
    outlineVariant = Color(0xFFE2E5EA),
    error = Color(0xFFC62828),
    onError = Color.White,
    errorContainer = Color(0xFFFDE4E4),
    onErrorContainer = Color(0xFF5F0B0B),
    scrim = Color.Black,
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFFF8A4C),
    onPrimary = Color(0xFF3D1300),
    primaryContainer = Color(0xFF4A1E08),
    onPrimaryContainer = Color(0xFFFFDCC8),
    inversePrimary = Brand.OrangeDeep,
    secondary = Color(0xFFA9AAFF),
    onSecondary = Color(0xFF1B1966),
    secondaryContainer = Color(0xFF2D2B6E),
    onSecondaryContainer = Color(0xFFE2E1FF),
    tertiary = Color(0xFF5EEAD4),
    onTertiary = Color(0xFF00332E),
    tertiaryContainer = Color(0xFF0B4A43),
    onTertiaryContainer = Color(0xFFC8F7EF),
    background = Brand.Ink,
    onBackground = Color(0xFFECEEF2),
    surface = Brand.Ink,
    onSurface = Color(0xFFECEEF2),
    surfaceVariant = Color(0xFF20242C),
    onSurfaceVariant = Color(0xFFA2A9B6),
    surfaceTint = Color(0xFFFF8A4C),
    inverseSurface = Color(0xFFECEEF2),
    inverseOnSurface = Color(0xFF1C1F25),
    surfaceBright = Color(0xFF262A33),
    surfaceDim = Brand.Ink,
    surfaceContainerLowest = Color(0xFF0F1116),
    surfaceContainerLow = Color(0xFF14171D),
    surfaceContainer = Color(0xFF1A1E25),
    surfaceContainerHigh = Color(0xFF21252D),
    surfaceContainerHighest = Color(0xFF292E37),
    outline = Color(0xFF6B7280),
    outlineVariant = Color(0xFF262A33),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF5F0B0B),
    errorContainer = Color(0xFF4A1414),
    onErrorContainer = Color(0xFFFFDAD6),
    scrim = Color.Black,
)

private val LightExtended = ExtendedColors(
    success = Color(0xFF15803D),
    warning = Color(0xFFB45309),
    critical = Color(0xFFDC2626),
    info = Color(0xFF2563EB),
    chart = listOf(
        Color(0xFFF2600C), Color(0xFF6366F1), Color(0xFF14B8A6), Color(0xFFEC4899),
        Color(0xFFF59E0B), Color(0xFF0EA5E9), Color(0xFF8B5CF6),
    ),
    skeleton = Color(0xFFE6E8EC),
    hairline = Color(0xFFE2E5EA),
    hero = Brush.linearGradient(listOf(Color(0xFFFF8A1F), Color(0xFFF2600C), Color(0xFFD9365E))),
    onHero = Color.White,
    dark = false,
)

private val DarkExtended = ExtendedColors(
    success = Color(0xFF4ADE80),
    warning = Color(0xFFFBBF24),
    critical = Color(0xFFF87171),
    info = Color(0xFF60A5FA),
    chart = listOf(
        Color(0xFFFF8A4C), Color(0xFF818CF8), Color(0xFF2DD4BF), Color(0xFFF472B6),
        Color(0xFFFBBF24), Color(0xFF38BDF8), Color(0xFFA78BFA),
    ),
    skeleton = Color(0xFF1F232B),
    hairline = Color(0xFF242832),
    hero = Brush.linearGradient(listOf(Color(0xFFE8650F), Color(0xFFC2410C), Color(0xFF9F1D4A))),
    onHero = Color.White,
    dark = true,
)

private val AppTypography = Typography().let { t ->
    t.copy(
        displayLarge = t.displayLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-1.5).sp),
        displayMedium = t.displayMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-1).sp),
        displaySmall = t.displaySmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp),
        headlineLarge = t.headlineLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp),
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp),
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp),
        titleSmall = t.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = t.bodyLarge.copy(letterSpacing = 0.sp),
        bodyMedium = t.bodyMedium.copy(letterSpacing = 0.sp),
        labelLarge = t.labelLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
        labelMedium = t.labelMedium.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.1.sp),
    )
}

val MonoStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp)

/** Small uppercase label used above groups ("OVERVIEW", "STABILITY"). */
val EyebrowStyle = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun FireLensTheme(mode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    CompositionLocalProvider(LocalExtendedColors provides if (dark) DarkExtended else LightExtended) {
        MaterialTheme(
            colorScheme = if (dark) DarkColors else LightColors,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}

object FireLens {
    val colors: ExtendedColors @Composable get() = LocalExtendedColors.current
}
