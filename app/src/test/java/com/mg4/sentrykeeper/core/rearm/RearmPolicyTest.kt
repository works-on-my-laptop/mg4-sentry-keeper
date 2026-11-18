package com.mg4.sentrykeeper.core.rearm

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class RearmPolicyTest {

    @Test
    fun offsetsAreAbsoluteAndOrdered() {
        assertEquals(5, RearmPolicy.maxAttempts)
        assertArrayEquals(
            longArrayOf(15_000L, 40_000L, 80_000L, 150_000L, 300_000L),
            RearmPolicy.offsetsMs(),
        )
        assertEquals(15_000L, RearmPolicy.offsetMs(1))
        assertEquals(300_000L, RearmPolicy.offsetMs(5))
    }

    @Test
    fun outOfRangeReturnsMinusOne() {
        assertEquals(-1L, RearmPolicy.offsetMs(0))
        assertEquals(-1L, RearmPolicy.offsetMs(6))
    }

    @Test
    fun describeMatchesPlan() {
        assertEquals("15s / 40s / 80s / 150s / 5min", RearmPolicy.describe())
    }
}
