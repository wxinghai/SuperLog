package com.xinghai.starlog.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontVariation
import com.xinghai.starlog.R
import androidx.compose.ui.unit.sp

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private val superFont = FontFamily(listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold,
    FontWeight.Bold, FontWeight.ExtraBold, FontWeight.Black).map { weight ->
    Font(R.font.nunito, weight = weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))
})
private fun text(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = superFont, fontWeight = weight,
    fontSize = size.sp, lineHeight = line.sp, letterSpacing = 0.sp,
)
val Typography = Typography(
    displaySmall = text(36, 44, FontWeight.Bold),
    headlineLarge = text(32, 40, FontWeight.Bold),
    headlineMedium = text(28, 36, FontWeight.Bold),
    headlineSmall = text(24, 32, FontWeight.Bold),
    titleLarge = text(22, 30, FontWeight.Bold),
    titleMedium = text(17, 24, FontWeight.SemiBold),
    titleSmall = text(15, 22, FontWeight.SemiBold),
    bodyLarge = text(16, 24), bodyMedium = text(14, 22), bodySmall = text(12, 18),
    labelLarge = text(14, 20, FontWeight.SemiBold),
    labelMedium = text(12, 18, FontWeight.Medium),
    labelSmall = text(11, 16, FontWeight.Medium),
)
