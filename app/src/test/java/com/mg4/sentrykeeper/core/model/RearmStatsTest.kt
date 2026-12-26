package com.mg4.sentrykeeper.core.model

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 补开统计（纯 Kotlin）：成功记账、同一本地日累加、跨午夜清零、重启后从持久化值恢复、两张卡的文案。
 *
 * 固定时区 + 固定毫秒，不读真实时钟；「失败 / 请求没被接受不写」由 `KeeperControllerTest` 覆盖，
 * 这个对象没有失败入口，只有 `recordSuccess`。
 */
class RearmStatsTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone)
            .toInstant()
            .toEpochMilli()

    // ---- 成功：写上次 + 计数 ----

    @Test
    fun successRecordsTheMomentAndStartsTodaysCount() {
        val now = at(2026, 12, 14, 15, 12)
        val stats = RearmStats().recordSuccess(now, zone)

        assertEquals(now, stats.lastSuccessAt)
        assertEquals("2026-12-14", stats.countDay)
        assertEquals(1, stats.countOnDay)
        assertEquals(1, stats.successCountToday(now, zone))
    }

    @Test
    fun sameLocalDayKeepsAdding() {
        val first = at(2026, 12, 14, 9, 5)
        val second = at(2026, 12, 14, 15, 12)
        val third = at(2026, 12, 14, 23, 59)
        val stats = RearmStats()
            .recordSuccess(first, zone)
            .recordSuccess(second, zone)
            .recordSuccess(third, zone)

        assertEquals(3, stats.countOnDay)
        assertEquals(3, stats.successCountToday(third, zone))
        assertEquals("上次补开取最近一次", third, stats.lastSuccessAt)
    }

    // ---- 跨午夜清零 ----

    @Test
    fun crossingLocalMidnightResetsTodaysCount() {
        val beforeMidnight = at(2026, 12, 14, 23, 59)
        val afterMidnight = at(2026, 12, 15, 0, 1)
        val stats = RearmStats()
            .recordSuccess(beforeMidnight, zone)
            .recordSuccess(beforeMidnight + 1, zone)
            .recordSuccess(afterMidnight, zone)

        assertEquals("2026-12-15", stats.countDay)
        assertEquals("跨天后从 1 重新起算", 1, stats.countOnDay)
        assertEquals(1, stats.successCountToday(afterMidnight, zone))
        assertEquals("昨天最后一次不能算今天", 0, stats.successCountToday(beforeMidnight, zone))
    }

    // ---- 重启恢复：从持久化的三个值构造新对象 ----

    @Test
    fun restoresFromPersistedValuesAfterRestart() {
        val persisted = at(2026, 12, 14, 15, 12)
        val restored = RearmStats(
            lastSuccessAt = persisted,
            countDay = "2026-12-14",
            countOnDay = 3,
        )
        val now = at(2026, 12, 14, 16, 0)

        assertEquals("15:12", restored.lastSuccessLabel(now, zone))
        assertEquals("整车已接受", restored.lastSuccessSubtitle())
        assertEquals("3 次", restored.todayCountLabel(now, zone))
        assertEquals("全部成功", restored.todayCountSubtitle(now, zone))

        val next = restored.recordSuccess(now, zone)
        assertEquals("重启后继续累加", 4, next.countOnDay)
    }

    @Test
    fun persistedCountFromYesterdayDoesNotCountToday() {
        val restored = RearmStats(
            lastSuccessAt = at(2026, 12, 13, 22, 30),
            countDay = "2026-12-13",
            countOnDay = 2,
        )
        val today = at(2026, 12, 14, 8, 0)

        assertEquals(0, restored.successCountToday(today, zone))
        assertEquals("0 次", restored.todayCountLabel(today, zone))
        assertEquals("今日暂无成功", restored.todayCountSubtitle(today, zone))
    }

    // ---- 空状态 ----

    @Test
    fun emptyStatsShowTheEmptyState() {
        val now = at(2026, 12, 14, 8, 0)
        val stats = RearmStats()

        assertEquals("—", stats.lastSuccessLabel(now, zone))
        assertEquals("暂无记录", stats.lastSuccessSubtitle())
        assertEquals("0 次", stats.todayCountLabel(now, zone))
        assertEquals("今日暂无成功", stats.todayCountSubtitle(now, zone))
    }

    // ---- 上次补开的时间格式 ----

    @Test
    fun todaysSuccessShowsZeroPaddedHoursAndMinutes() {
        val now = at(2026, 12, 14, 20, 0)
        val stats = RearmStats().recordSuccess(at(2026, 12, 14, 9, 5), zone)

        assertEquals("09:05", stats.lastSuccessLabel(now, zone))
    }

    @Test
    fun earlierSuccessShowsMonthDayAndTime() {
        val now = at(2026, 12, 14, 8, 0)
        val stats = RearmStats().recordSuccess(at(2026, 12, 3, 7, 8), zone)

        assertEquals("12-03 07:08", stats.lastSuccessLabel(now, zone))
    }

    @Test
    fun labelUsesTheMachineZoneNotUtc() {
        // 车机本地 2026-12-14 00:30（UTC+8）= UTC 2026-12-13 16:30；渲染时刻 = 本地 10:00 = UTC 02:00。
        val success = at(2026, 12, 14, 0, 30)
        val now = at(2026, 12, 14, 10, 0)
        val stats = RearmStats().recordSuccess(success, zone)

        assertEquals("按车机时区还是今天", "00:30", stats.lastSuccessLabel(now, zone))
        assertEquals(
            "同一毫秒按 UTC 已跨天，会多出日期前缀",
            "12-13 16:30",
            stats.lastSuccessLabel(now, ZoneId.of("UTC")),
        )
    }

    @Test
    fun todayCountSubtitleSaysAllSucceededOnlyWhenThereIsACount() {
        val now = at(2026, 12, 14, 8, 0)

        assertEquals("今日暂无成功", RearmStats().todayCountSubtitle(now, zone))
        assertEquals(
            "全部成功",
            RearmStats().recordSuccess(now, zone).todayCountSubtitle(now, zone),
        )
    }

    // ---- 午夜边界：界面跨天重算的时机 ----

    @Test
    fun nextLocalMidnightIsTomorrowsZeroOClock() {
        // 本地 2026-12-14 23:59:59.500 → 2026-12-15 00:00:00.000。
        val beforeMidnight = at(2026, 12, 14, 23, 59) + 59_500L

        assertEquals(at(2026, 12, 15, 0, 0), nextLocalMidnightMillis(beforeMidnight, zone))
        assertEquals(at(2026, 12, 15, 0, 0), nextLocalMidnightMillis(at(2026, 12, 14, 8, 0), zone))
    }

    @Test
    fun nextLocalMidnightStillMovesForwardExactlyAtMidnight() {
        val midnight = at(2026, 12, 14, 0, 0)

        // 正好零点时「下一次」是明天的零点，不是同一毫秒，否则 delay(0) 会空转。
        assertEquals(at(2026, 12, 15, 0, 0), nextLocalMidnightMillis(midnight, zone))
    }
}
