package com.xinghai.starlog.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

/** Decorative identity only: status and selection also keep their text/icon semantics. */
object StarPalette {
    val Blue = Color(0xFFE9F5FF)
    val Pink = Blue
    val Yellow = Blue
    val Green = Color(0xFFE6FBF2)
    val Peach = Blue
    val Cyan = Blue
    val Lavender = Blue
    val Ink = Color(0xFF141519)
    val Mist = Color(0xFFFAF8F3)
    val ActionBlue = Color(0xFFE8512B)
    val BlueTint = Color(0xFFFFF0E9)
    val BlueWash = Color(0xFFFCE1D4)
    val GreenInk = Color(0xFF16845B)
    val GreenTint = Color(0xFFE6FBF2)
    internal val cards = listOf(Blue)
}

/** Explicit muscle identities stay stable across filtering, sorting and new categories. */
@Composable
@Suppress("UNUSED_PARAMETER")
fun starPastel(key: String): Color {
    return if (MaterialTheme.colorScheme.background.luminance() < 0.5f)
        MaterialTheme.colorScheme.surfaceContainerLow
    else StarPalette.BlueTint
}

@Composable
@Suppress("UNUSED_PARAMETER")
fun starDotColor(key: String): Color {
    return if (MaterialTheme.colorScheme.background.luminance() < 0.5f)
        lerp(MaterialTheme.colorScheme.surface, StarPalette.ActionBlue, 0.72f)
    else Color(0xFF2AC98E)
}

@Composable
@Suppress("UNUSED_PARAMETER")
fun starSelectedFill(key: String): Color {
    return if (MaterialTheme.colorScheme.background.luminance() < 0.5f)
        Color(0xFF354653)
    else StarPalette.ActionBlue
}

@Composable
@Suppress("UNUSED_PARAMETER")
fun starSelectedBorder(key: String): Color {
    return if (MaterialTheme.colorScheme.background.luminance() < 0.5f)
        Color(0xFF91A8BA)
    else StarPalette.ActionBlue
}

@Composable
fun starPastelInk(): Color = MaterialTheme.colorScheme.onSurface

/** Opaque readable color block; translucency belongs to the sheen and navigation. */
@Composable
@Suppress("UNUSED_PARAMETER")
fun starGlassColor(key: String): Color =
    MaterialTheme.colorScheme.surface

/** A single bright perimeter replaces stacked grey outlines. */
@Composable
fun starGlassBorder(): Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f)
        Color(0xFF84939D).copy(alpha = 0.28f)
    else Color(0xFFE3E3DE)
