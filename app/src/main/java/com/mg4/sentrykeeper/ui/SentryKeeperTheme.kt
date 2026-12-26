package com.mg4.sentrykeeper.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Window
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.WindowCompat
import com.mg4.sentrykeeper.ui.theme.KeeperShapes
import com.mg4.sentrykeeper.ui.theme.keeperTypography
import com.mg4.sentrykeeper.ui.theme.themeColorScheme

/**
 * 窗口尺寸由 Activity 的内容区提供。明暗跟随系统。
 */
@Composable
fun SentryKeeperTheme(
    content: @Composable () -> Unit,
) {
    val dark = isSystemInDarkTheme()
    val colorScheme = themeColorScheme(dark)
    val view = LocalView.current

    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            applySystemBars(window, colorScheme.surface.toArgb(), dark)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale = layoutScaleFor(maxWidth.value, maxHeight.value)
        val typography = remember(scale) { keeperTypography(scale) }
        val shapes = remember(scale) { Shapes(extraLarge = KeeperShapes.card(scale)) }
        CompositionLocalProvider(LocalLayoutScale provides scale) {
            MaterialTheme(
                colorScheme = colorScheme,
                typography = typography,
                shapes = shapes,
                content = content,
            )
        }
    }
}

internal fun resolveSurfaceArgb(systemDark: Boolean): Int =
    themeColorScheme(systemDark).surface.toArgb()

@Suppress("DEPRECATION")
internal fun applySystemBars(window: Window, surfaceArgb: Int, dark: Boolean) {
    window.statusBarColor = surfaceArgb
    window.navigationBarColor = surfaceArgb
    window.setBackgroundDrawable(surfaceArgb.toDrawable())

    val controller = WindowCompat.getInsetsController(window, window.decorView)
    controller.isAppearanceLightStatusBars = !dark
    controller.isAppearanceLightNavigationBars = !dark
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
