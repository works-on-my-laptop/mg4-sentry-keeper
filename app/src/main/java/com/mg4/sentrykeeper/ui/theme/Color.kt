package com.mg4.sentrykeeper.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/*
 * 全 App 唯一写颜色字面量的文件。鲜艳车机蓝提供浅色与深色 ColorScheme；组件只取 MaterialTheme 的 role，不自己拼颜色。
 *
 * 设计稿的颜色表只定义了核心 role；未使用的 role 取同一 ramp 内最近 role 的值，
 * 不引入新色相。派生规则：
 *  - background / onBackground、inverseSurface / inverseOnSurface 取 surface / onSurface；
 *  - surfaceVariant 取 surfaceContainerHighest，inversePrimary / surfaceTint 取 primary；
 *  - tertiary 一族取 secondary 一族（设计里没有第三色相）；
 *  - surfaceBright / surfaceDim 取同 ramp 的 surface / surfaceContainerHighest / Lowest；
 *  - primary / secondary 的 fixed 一族分别取各自 container 一族的值；
 *  - scrim 沿用设计稿的黑色透明度（浅色 32%，深色 55%）。
 */

/** 鲜艳 / Fidelity · 浅色（默认配色）。 */
private val FidelityLight = lightColorScheme(
    primary = Color(0xFF005EAE),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF0077D9),
    onPrimaryContainer = Color(0xFFFFFFFF),
    inversePrimary = Color(0xFF005EAE),
    secondary = Color(0xFF455F86),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFB9D3FF),
    onSecondaryContainer = Color(0xFF415B81),
    tertiary = Color(0xFF455F86),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFB9D3FF),
    onTertiaryContainer = Color(0xFF415B81),
    background = Color(0xFFF9F9FF),
    onBackground = Color(0xFF181C22),
    surface = Color(0xFFF9F9FF),
    onSurface = Color(0xFF181C22),
    surfaceVariant = Color(0xFFE0E2EB),
    onSurfaceVariant = Color(0xFF414752),
    surfaceTint = Color(0xFF005EAE),
    inverseSurface = Color(0xFF181C22),
    inverseOnSurface = Color(0xFFF9F9FF),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    outline = Color(0xFF717784),
    outlineVariant = Color(0xFFC0C7D5),
    scrim = Color(0x52000000),
    surfaceBright = Color(0xFFF9F9FF),
    surfaceContainer = Color(0xFFECEDF6),
    surfaceContainerHigh = Color(0xFFE6E8F1),
    surfaceContainerHighest = Color(0xFFE0E2EB),
    surfaceContainerLow = Color(0xFFF1F3FC),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFE0E2EB),
    primaryFixed = Color(0xFF0077D9),
    primaryFixedDim = Color(0xFF0077D9),
    onPrimaryFixed = Color(0xFFFFFFFF),
    onPrimaryFixedVariant = Color(0xFFFFFFFF),
    secondaryFixed = Color(0xFFB9D3FF),
    secondaryFixedDim = Color(0xFFB9D3FF),
    onSecondaryFixed = Color(0xFF415B81),
    onSecondaryFixedVariant = Color(0xFF415B81),
    tertiaryFixed = Color(0xFFB9D3FF),
    tertiaryFixedDim = Color(0xFFB9D3FF),
    onTertiaryFixed = Color(0xFF415B81),
    onTertiaryFixedVariant = Color(0xFF415B81),
)

/** 鲜艳 / Fidelity · 深色。 */
private val FidelityDark = darkColorScheme(
    primary = Color(0xFFA5C8FF),
    onPrimary = Color(0xFF00315F),
    primaryContainer = Color(0xFF0077D9),
    onPrimaryContainer = Color(0xFFFFFFFF),
    inversePrimary = Color(0xFFA5C8FF),
    secondary = Color(0xFFADC8F4),
    onSecondary = Color(0xFF143155),
    secondaryContainer = Color(0xFF2F4A6F),
    onSecondaryContainer = Color(0xFF9FBAE5),
    tertiary = Color(0xFFADC8F4),
    onTertiary = Color(0xFF143155),
    tertiaryContainer = Color(0xFF2F4A6F),
    onTertiaryContainer = Color(0xFF9FBAE5),
    background = Color(0xFF101419),
    onBackground = Color(0xFFE0E2EB),
    surface = Color(0xFF101419),
    onSurface = Color(0xFFE0E2EB),
    surfaceVariant = Color(0xFF31353B),
    onSurfaceVariant = Color(0xFFC0C7D5),
    surfaceTint = Color(0xFFA5C8FF),
    inverseSurface = Color(0xFFE0E2EB),
    inverseOnSurface = Color(0xFF101419),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF8B919E),
    outlineVariant = Color(0xFF414752),
    scrim = Color(0x8C000000),
    surfaceBright = Color(0xFF31353B),
    surfaceContainer = Color(0xFF1C2026),
    surfaceContainerHigh = Color(0xFF272A30),
    surfaceContainerHighest = Color(0xFF31353B),
    surfaceContainerLow = Color(0xFF181C22),
    surfaceContainerLowest = Color(0xFF0B0E14),
    surfaceDim = Color(0xFF0B0E14),
    primaryFixed = Color(0xFF0077D9),
    primaryFixedDim = Color(0xFF0077D9),
    onPrimaryFixed = Color(0xFFFFFFFF),
    onPrimaryFixedVariant = Color(0xFFFFFFFF),
    secondaryFixed = Color(0xFF2F4A6F),
    secondaryFixedDim = Color(0xFF2F4A6F),
    onSecondaryFixed = Color(0xFF9FBAE5),
    onSecondaryFixedVariant = Color(0xFF9FBAE5),
    tertiaryFixed = Color(0xFF2F4A6F),
    tertiaryFixedDim = Color(0xFF2F4A6F),
    onTertiaryFixed = Color(0xFF9FBAE5),
    onTertiaryFixedVariant = Color(0xFF9FBAE5),
)

internal fun themeColorScheme(dark: Boolean): ColorScheme =
    if (dark) FidelityDark else FidelityLight

/** 哨兵主面板的背景与前景配对。 */
internal data class SentryPanelColors(val container: Color, val content: Color)

internal fun sentryPanelColors(scheme: ColorScheme): SentryPanelColors =
    SentryPanelColors(scheme.primaryContainer, scheme.onPrimaryContainer)
