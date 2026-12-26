package com.mg4.sentrykeeper.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SentryPanelColorsTest {

    @Test
    fun enabledPanelUsesCarBlueInLightAndDark() {
        for (dark in listOf(false, true)) {
            val scheme = themeColorScheme(dark)
            val panel = sentryPanelColors(scheme)
            assertEquals(Color(0xFF0077D9), panel.container)
            assertEquals(Color(0xFFFFFFFF), panel.content)
        }
    }

    @Test
    fun panelAndNavigationContrastInLightAndDark() {
        for (dark in listOf(false, true)) {
            val scheme = themeColorScheme(dark)
            val panel = sentryPanelColors(scheme)
            assertContrastAtLeast("ON dark=$dark", panel.container, panel.content)
            assertContrastAtLeast("OFF dark=$dark", scheme.errorContainer, scheme.onErrorContainer)
            assertContrastAtLeast("未知 dark=$dark", scheme.surfaceContainer, scheme.onSurface)
            assertContrastAtLeast("导航选中 dark=$dark", scheme.secondaryContainer, scheme.onSecondaryContainer)
        }
    }

    private fun assertContrastAtLeast(label: String, background: Color, content: Color) {
        val ratio = contrastRatio(background, content)
        assertTrue("$label 对比度 $ratio 低于 4.5:1", ratio >= 4.5)
    }

    /** WCAG 相对亮度对比度，通道为 sRGB 0–1 浮点。 */
    private fun contrastRatio(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        val lighter = maxOf(la, lb)
        val darker = minOf(la, lb)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun luminance(color: Color): Double =
        0.2126 * linearized(color.red.toDouble()) +
            0.7152 * linearized(color.green.toDouble()) +
            0.0722 * linearized(color.blue.toDouble())

    private fun linearized(channel: Double): Double =
        if (channel <= 0.03928) {
            channel / 12.92
        } else {
            ((channel + 0.055) / 1.055).pow(2.4)
        }
}
