package com.mg4.sentrykeeper.core.rearm

object RearmPolicy {

    private val offsets = longArrayOf(
        15_000L,
        40_000L,
        80_000L,
        150_000L,
        300_000L,
    )

    val maxAttempts: Int
        get() = offsets.size

    fun offsetMs(index: Int): Long =
        if (index in 1..offsets.size) offsets[index - 1] else -1L

    fun offsetsMs(): LongArray = offsets.copyOf()

    fun describe(): String = offsets.joinToString(" / ") { ms ->
        if (ms % 60_000L == 0L) "${ms / 60_000L}min" else "${ms / 1_000L}s"
    }
}
