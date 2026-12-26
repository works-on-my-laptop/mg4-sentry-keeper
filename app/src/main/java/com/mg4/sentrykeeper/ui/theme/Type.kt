package com.mg4.sentrykeeper.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** M3 字阶以参考画布为基准，保留系统字体比例。 */
internal fun keeperTypography(scale: Float): Typography {
    fun style(size: Int, lineHeight: Int, weight: FontWeight) = TextStyle(
        fontSize = (size * scale).sp,
        lineHeight = (lineHeight * scale).sp,
        fontWeight = weight,
    )

    val title = FontWeight.Medium
    val body = FontWeight.Normal
    val display = style(108, 112, title)
    val headline = style(60, 68, title)
    val paragraph = style(30, 42, body)
    return Typography(
        displayLarge = display,
        displayMedium = display,
        displaySmall = display,
        headlineLarge = headline,
        headlineMedium = style(52, 60, title),
        headlineSmall = headline,
        titleLarge = style(48, 56, title),
        titleMedium = style(30, 36, title),
        titleSmall = style(36, 44, title),
        bodyLarge = style(36, 50, body),
        bodyMedium = paragraph,
        bodySmall = paragraph,
        labelLarge = style(28, 36, body),
        labelMedium = style(26, 34, body),
        labelSmall = style(24, 32, body),
    )
}
