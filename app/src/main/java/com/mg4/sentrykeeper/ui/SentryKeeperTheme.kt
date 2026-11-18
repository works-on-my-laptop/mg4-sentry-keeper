package com.mg4.sentrykeeper.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Window
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.WindowCompat
import com.mg4.sentrykeeper.core.model.ThemeMode

@Composable
fun SentryKeeperTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit,
) {
    val dark = resolveDark(themeMode, androidx.compose.foundation.isSystemInDarkTheme())
    val colorScheme = if (dark) darkColorScheme() else lightColorScheme()
    val view = LocalView.current

    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            applySystemBars(window, colorScheme.surface.toArgb(), dark)
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography(),
        shapes = Shapes(),
        content = content,
    )
}

internal fun resolveDark(themeMode: ThemeMode, systemDark: Boolean): Boolean = when (themeMode) {
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
    ThemeMode.SYSTEM -> systemDark
}

internal fun resolveSurfaceArgb(themeMode: ThemeMode, systemDark: Boolean): Int {
    val dark = resolveDark(themeMode, systemDark)
    return (if (dark) darkColorScheme().surface else lightColorScheme().surface).toArgb()
}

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
