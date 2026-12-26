package com.mg4.sentrykeeper.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LayoutScaleTest {
    @Test
    fun theSmallerWindowRatioDeterminesTheUniformScale() {
        assertEquals(0.5f, layoutScaleFor(1280f, 1000f), 0.0001f)
        assertEquals(0.5f, layoutScaleFor(2000f, 616f), 0.0001f)
    }

    @Test
    fun windowsAtOrAboveTheReferenceSizeDoNotEnlargeTheLayout() {
        assertEquals(1f, layoutScaleFor(2560f, 1232f), 0.0001f)
        assertEquals(1f, layoutScaleFor(3000f, 1500f), 0.0001f)
    }
}
