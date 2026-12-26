package com.mg4.sentrykeeper.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private const val REFERENCE_WIDTH = 2560f
private const val REFERENCE_HEIGHT = 1232f

internal fun layoutScaleFor(width: Float, height: Float): Float =
    minOf(1f, width / REFERENCE_WIDTH, height / REFERENCE_HEIGHT)

internal val LocalLayoutScale = staticCompositionLocalOf { 1f }

internal val Int.layoutDp: Dp
    @Composable get() = (this * LocalLayoutScale.current).dp
