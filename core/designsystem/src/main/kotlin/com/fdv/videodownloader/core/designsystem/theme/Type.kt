package com.fdv.videodownloader.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// System font, six styles; other M3 slots reuse the nearest style.

private fun style(size: Int, lineHeight: Int, weight: FontWeight) = TextStyle(
    fontFamily = FontFamily.Default,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = 0.sp,
)

private val TitleLarge = style(22, 28, FontWeight.Normal)
private val TitleMedium = style(16, 24, FontWeight.Medium)
private val BodyLarge = style(16, 24, FontWeight.Normal)
private val BodyMedium = style(14, 20, FontWeight.Normal)
private val LabelLarge = style(14, 20, FontWeight.Medium)
private val BodySmall = style(12, 16, FontWeight.Normal)
private val LabelMedium = style(12, 16, FontWeight.Medium) // NavigationBar label (component default)

internal val FdvTypography = Typography(
    displayLarge = TitleLarge,
    displayMedium = TitleLarge,
    displaySmall = TitleLarge,
    headlineLarge = TitleLarge,
    headlineMedium = TitleLarge,
    headlineSmall = TitleLarge,
    titleLarge = TitleLarge,
    titleMedium = TitleMedium,
    titleSmall = LabelLarge,
    bodyLarge = BodyLarge,
    bodyMedium = BodyMedium,
    bodySmall = BodySmall,
    labelLarge = LabelLarge,
    labelMedium = LabelMedium,
    labelSmall = LabelMedium,
)

/** Tabular figures for lines whose numbers change continuously. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")
