package com.galaxyalarm.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.galaxyalarm.R

private val Nunito = FontFamily(
    Font(R.font.nunito_regular, FontWeight.Normal),
    Font(R.font.nunito_semibold, FontWeight.SemiBold),
    Font(R.font.nunito_bold, FontWeight.Bold),
    Font(R.font.nunito_extrabold, FontWeight.ExtraBold),
)

// One dark palette: action blue, ice for upcoming times, mint for enabled,
// slate for OFF, amber for attention and coral for destructive actions.
val Accent = Color(0xFF91BDFF)
val AccentDim = Color(0xFF203962)
val Next = Color(0xFF77D9FF)
val Danger = Color(0xFFFF8994)
val Warn = Color(0xFFFFCA79)
val Ok = Color(0xFF58E7BC)
val Bg = Color(0xFF060A12)
val Surface1 = Color(0xFF121A27)
val Surface2 = Color(0xFF202D40)
val OnSurfaceDim = Color(0xFFB2BFD1)
val Off = Color(0xFF9BAABF)
val AmColor = Color(0xFFB4D6FF)
val PmColor = Color(0xFFD0BDFF)
val Ink = Color(0xFF071728)
private val Porcelain = Color(0xFFF3F8FF)

private val DarkColors = darkColorScheme(
    primary = Accent,
    onPrimary = Ink,
    primaryContainer = AccentDim,
    onPrimaryContainer = Porcelain,
    secondary = Ok,
    onSecondary = Ink,
    secondaryContainer = Color(0xFF12483F),
    onSecondaryContainer = Color(0xFFB2FEE6),
    tertiary = Next,
    onTertiary = Ink,
    error = Danger,
    onError = Ink,
    errorContainer = Color(0xFF712338),
    onErrorContainer = Color(0xFFFFD9DC),
    background = Bg,
    onBackground = Porcelain,
    surface = Surface1,
    onSurface = Porcelain,
    surfaceVariant = Surface2,
    onSurfaceVariant = OnSurfaceDim,
    surfaceContainerLowest = Bg,
    surfaceContainerLow = Surface1,
    surfaceContainer = Color(0xFF182333),
    surfaceContainerHigh = Color(0xFF1E2A3D),
    surfaceContainerHighest = Surface2,
    outline = Color(0xFF8195AF),
    outlineVariant = Color(0xFF40526B),
)

@Composable
internal fun alarmSwitchColors(active: Color = Ok) = SwitchDefaults.colors(
    checkedThumbColor = Ink,
    checkedTrackColor = active,
    checkedBorderColor = active,
    uncheckedThumbColor = Off,
    uncheckedTrackColor = Surface2,
    uncheckedBorderColor = Color(0xFF758BA6),
)

private val AppTypography = Typography(
    displayLarge = TextStyle(fontFamily = Nunito, fontWeight = FontWeight.ExtraBold, fontSize = 56.sp),
    headlineLarge = TextStyle(fontFamily = Nunito, fontWeight = FontWeight.ExtraBold, fontSize = 34.sp),
    headlineMedium = TextStyle(fontFamily = Nunito, fontWeight = FontWeight.Bold, fontSize = 28.sp),
    titleLarge = TextStyle(fontFamily = Nunito, fontWeight = FontWeight.Bold, fontSize = 22.sp),
    titleMedium = TextStyle(fontFamily = Nunito, fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
    bodyLarge = TextStyle(fontFamily = Nunito, fontWeight = FontWeight.Normal, fontSize = 16.sp),
    bodyMedium = TextStyle(fontFamily = Nunito, fontWeight = FontWeight.Normal, fontSize = 15.sp),
    labelSmall = TextStyle(fontFamily = Nunito, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = OnSurfaceDim),
)

@Composable
fun GalaxyAlarmTheme(content: @Composable () -> Unit) {
    @Suppress("UNUSED_EXPRESSION") isSystemInDarkTheme() // 常にダーク基調
    MaterialTheme(colorScheme = DarkColors, typography = AppTypography, content = content)
}
