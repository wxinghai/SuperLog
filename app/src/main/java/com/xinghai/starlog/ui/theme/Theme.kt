package com.xinghai.starlog.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val LightColors = lightColorScheme(
    primary = StarPalette.ActionBlue, onPrimary = Color.White,
    primaryContainer = StarPalette.BlueTint, onPrimaryContainer = Color(0xFF263B58),
    secondary = StarPalette.GreenInk, onSecondary = Color.White,
    secondaryContainer = StarPalette.GreenTint, onSecondaryContainer = Color(0xFF46594A),
    tertiary = Color(0xFF718392), onTertiary = Color.White,
    tertiaryContainer = StarPalette.Cyan, onTertiaryContainer = Color(0xFF475A61),
    background = Color(0xFFF6F4EE), onBackground = StarPalette.Ink,
    surface = Color.White, onSurface = StarPalette.Ink,
    surfaceVariant = Color(0xFFF1EFE7), onSurfaceVariant = Color(0xFF696A73),
    surfaceTint = Color.Transparent,
    surfaceDim = Color(0xFFE5EBF2), surfaceBright = Color.White,
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF6F8FB),
    surfaceContainer = Color(0xFFF0F3F7), surfaceContainerHigh = Color(0xFFF1EFE7),
    surfaceContainerHighest = Color(0xFFDFE6F0),
    outline = Color(0xFF8C98A8), outlineVariant = Color(0xFFEBE6DC),
    error = Color(0xFF902842), onError = Color.White,
    errorContainer = Color(0xFFFADDE3), onErrorContainer = Color(0xFF721E35),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFF9DBDE0), onPrimary = Color(0xFF193654),
    primaryContainer = Color(0xFF345577), onPrimaryContainer = Color(0xFFD8E8F8),
    secondary = Color(0xFFAFC0B0), onSecondary = Color(0xFF2B392E),
    secondaryContainer = Color(0xFF3B4A3F), onSecondaryContainer = Color(0xFFDDE8DD),
    tertiary = Color(0xFFB5C2C8), onTertiary = Color(0xFF303B40),
    tertiaryContainer = Color(0xFF414D52), onTertiaryContainer = Color(0xFFDCE5E8),
    background = Color(0xFF171E26), onBackground = Color(0xFFE8EEF5),
    surface = Color(0xFF222C36), onSurface = Color(0xFFE8EEF5),
    surfaceVariant = Color(0xFF354554), onSurfaceVariant = Color(0xFFC4D1DC),
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = Color(0xFF171E26), surfaceContainerLow = Color(0xFF1E2832),
    surfaceContainer = Color(0xFF293642), surfaceContainerHigh = Color(0xFF334250),
    surfaceContainerHighest = Color(0xFF3E4F5D),
    outline = Color(0xFF98AAB9), outlineVariant = Color(0xFF4B5D6B),
    error = Color(0xFFFFB1C1), onError = Color(0xFF641D31),
    errorContainer = Color(0xFF592E3B), onErrorContainer = Color(0xFFFFDDE5),
)
private val StarShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun StarLogTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = Typography, shapes = StarShapes, content = content)
}
