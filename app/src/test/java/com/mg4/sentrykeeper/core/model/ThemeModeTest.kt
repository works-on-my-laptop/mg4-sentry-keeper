package com.mg4.sentrykeeper.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeModeTest {

    @Test
    fun knownKeysMap() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromKey(null))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromKey("SYSTEM"))
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromKey("LIGHT"))
        assertEquals(ThemeMode.DARK, ThemeMode.fromKey("DARK"))
    }

    @Test
    fun unknownKeyFallsBackToSystem() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromKey("SOMETHING"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromKey("0"))
    }
}
