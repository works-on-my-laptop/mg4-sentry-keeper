package com.mg4.sentrykeeper.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

internal object KeeperShapes {
    fun panel(scale: Float) = RoundedCornerShape((48 * scale).dp)
    fun card(scale: Float) = RoundedCornerShape((32 * scale).dp)
}
