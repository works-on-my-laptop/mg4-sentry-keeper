package com.mg4.sentrykeeper.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 状态页展示模型（纯 Kotlin，无 Compose、不睡真实时间）。
 *
 * 断言的都是外部可观察的结果：hero 文案与档位、四卡 / 恢复按钮是否出现、哨兵与电量文案。
 * 六个优先级分支按「第一条命中即返回」的顺序各有一条用例，顺带覆盖优先级本身。
 */
class WatchingViewTest {

    private fun input(
        enabled: Boolean = true,
        linked: Boolean = true,
        status: Int = SentryStatus.ON,
        paused: Boolean = false,
        pauseReason: String? = null,
        gateEnabled: Boolean = true,
        gateThreshold: Int = 20,
        socPercent: Float? = 62f,
        gateBlocked: Boolean = false,
        nextAttemptAt: Long? = null,
        attemptIndex: Int = 0,
        nowMillis: Long = 0L,
    ) = WatchingInput(
        enabled = enabled,
        linked = linked,
        status = status,
        paused = paused,
        pauseReason = pauseReason,
        gateEnabled = gateEnabled,
        gateThreshold = gateThreshold,
        socPercent = socPercent,
        gateBlocked = gateBlocked,
        nextAttemptAt = nextAttemptAt,
        attemptIndex = attemptIndex,
        nowMillis = nowMillis,
    )

    // ---- 优先级 1：关闭 ----

    @Test
    fun disabledShowsClosedHeroAndHidesCards() {
        val view = WatchingView.from(
            input(
                enabled = false,
                linked = true,
                status = SentryStatus.ON,
                socPercent = 62f,
                nextAttemptAt = 15_000L,
            ),
        )

        assertEquals("看守已关闭", view.heroTitle)
        assertEquals("服务已停止，无法读取哨兵状态。关闭看守不会关闭车机哨兵。", view.heroSubtitle)
        assertEquals(HeroIcon.SYNC_DISABLED, view.heroIcon)
        assertFalse("关闭时四卡整排隐藏", view.showCards)
        assertFalse("关闭时没有恢复按钮", view.showResume)
    }

    @Test
    fun disabledNeverShowsTheOldSentryStatus() {
        val view = WatchingView.from(input(enabled = false, status = SentryStatus.ON))

        assertEquals("状态未知", view.sentry.label)
        assertEquals(FactTone.UNKNOWN, view.sentry.tone)
    }

    @Test
    fun disabledNeverShowsTheOldSocReading() {
        val view = WatchingView.from(input(enabled = false, socPercent = 62f))

        assertEquals("—", view.socLabel)
        assertEquals("读不到", view.socSubtitle)
        assertFalse(view.socWarn)
    }

    // ---- 优先级 2：正在连接 ----

    @Test
    fun connectingWinsOverPauseAndCountdown() {
        val view = WatchingView.from(
            input(
                enabled = true,
                linked = false,
                paused = true,
                pauseReason = "unstable",
                gateBlocked = true,
                gateEnabled = true,
                socPercent = 18f,
                nextAttemptAt = 15_000L,
                attemptIndex = 1,
            ),
        )

        assertEquals("正在连接", view.heroTitle)
        assertEquals("正在连接车机服务，连接后自动补开。", view.heroSubtitle)
        assertEquals(HeroIcon.SYNC, view.heroIcon)
        assertFalse("正在连接时四卡隐藏", view.showCards)
        assertFalse("正在连接不提供重试按钮", view.showResume)
    }

    // ---- 优先级 3：失败保护暂停 ----

    @Test
    fun unstablePauseShowsResume() {
        val view = WatchingView.from(
            input(
                paused = true,
                pauseReason = "unstable",
                status = SentryStatus.OFF,
                nextAttemptAt = 40_000L,
                attemptIndex = 2,
            ),
        )

        assertEquals("已暂停", view.heroTitle)
        assertEquals("连续 3 次补开后又被关闭，需要手动恢复。", view.heroSubtitle)
        assertEquals(HeroIcon.PAUSE, view.heroIcon)
        assertTrue("暂停时四卡仍可见", view.showCards)
        assertTrue("失败暂停要有人工恢复入口", view.showResume)
    }

    @Test
    fun frequencyPauseExplainsTheWindow() {
        val view = WatchingView.from(
            input(paused = true, pauseReason = "frequency", status = SentryStatus.OFF),
        )

        assertEquals("已暂停", view.heroTitle)
        assertEquals("30 分钟内补开次数过多，需要手动恢复。", view.heroSubtitle)
        assertTrue(view.showResume)
    }

    @Test
    fun failurePauseWinsOverGatePause() {
        val view = WatchingView.from(
            input(
                paused = true,
                pauseReason = "unstable",
                status = SentryStatus.OFF,
                gateBlocked = true,
                socPercent = 18f,
                gateThreshold = 20,
            ),
        )

        assertEquals("已暂停", view.heroTitle)
        assertFalse("失败暂停标题不带低电量", view.heroTitle.contains("低电量"))
        assertEquals("连续 3 次补开后又被关闭，需要手动恢复。", view.heroSubtitle)
        assertEquals(HeroIcon.PAUSE, view.heroIcon)
        assertTrue("失败优先于低电量暂停，要有恢复按钮", view.showResume)
    }

    // ---- 优先级 4：低电量暂停 ----

    @Test
    fun gatePauseHasNoResumeAndExplainsTheReleaseLine() {
        val view = WatchingView.from(
            input(
                status = SentryStatus.OFF,
                gateBlocked = true,
                socPercent = 18f,
                gateThreshold = 20,
            ),
        )

        assertEquals("已暂停 · 低电量", view.heroTitle)
        assertEquals("电量回升至 23% 后自动继续。", view.heroSubtitle)
        assertEquals(HeroIcon.BATTERY_ALERT, view.heroIcon)
        assertTrue(view.showCards)
        assertFalse("低电量暂停没有恢复按钮", view.showResume)
        assertTrue("被拦时电量数值用 error 色", view.socWarn)
        assertEquals("低于阈值 20%", view.socSubtitle)
    }

    @Test
    fun gatePauseDoesNotApplyWhenSentryIsAlreadyOn() {
        val view = WatchingView.from(
            input(
                status = SentryStatus.ON,
                gateBlocked = true,
                socPercent = 18f,
            ),
        )

        assertEquals("运行中", view.heroTitle)
        assertFalse(view.showResume)
    }

    @Test
    fun gatePauseDoesNotApplyWithoutASocReading() {
        val view = WatchingView.from(
            input(status = SentryStatus.OFF, gateBlocked = true, socPercent = null),
        )

        assertEquals("读不到电量时闸门 fail-open", "运行中", view.heroTitle)
    }

    @Test
    fun gatePauseDoesNotApplyWhenGateIsOff() {
        val view = WatchingView.from(
            input(
                status = SentryStatus.OFF,
                gateBlocked = true,
                gateEnabled = false,
                socPercent = 18f,
            ),
        )

        assertEquals("运行中", view.heroTitle)
        assertEquals("低电量保护已关闭", view.socSubtitle)
    }

    // ---- 优先级 5：正在补开 ----

    @Test
    fun countdownShowsAttemptIndexAndRemainingTime() {
        val view = WatchingView.from(
            input(
                status = SentryStatus.OFF,
                nextAttemptAt = 100_000L,
                attemptIndex = 1,
                nowMillis = 89_000L,
            ),
        )

        assertEquals("正在补开", view.heroTitle)
        assertEquals("第 1 次尝试 · 00:11 后重试。", view.heroSubtitle)
        assertEquals(HeroIcon.SYNC, view.heroIcon)
        assertTrue(view.showCards)
        assertFalse(view.showResume)
    }

    @Test
    fun countdownKeepsMinutesWhenLongerThanOneMinute() {
        val view = WatchingView.from(
            input(
                status = SentryStatus.OFF,
                nextAttemptAt = 300_000L,
                attemptIndex = 3,
                nowMillis = 210_000L,
            ),
        )

        assertEquals("第 3 次尝试 · 01:30 后重试。", view.heroSubtitle)
    }

    @Test
    fun countdownShowsInProgressWhenTheShotIsDue() {
        val due = WatchingView.from(
            input(status = SentryStatus.OFF, nextAttemptAt = 15_000L, attemptIndex = 2, nowMillis = 15_000L),
        )
        assertEquals("第 2 次尝试 · 补开中…", due.heroSubtitle)

        val overdue = WatchingView.from(
            input(status = SentryStatus.OFF, nextAttemptAt = 15_000L, attemptIndex = 2, nowMillis = 20_000L),
        )
        assertEquals("第 2 次尝试 · 补开中…", overdue.heroSubtitle)
    }

    // ---- 优先级 6：运行中 ----

    @Test
    fun runningShowsHeroAndCards() {
        val view = WatchingView.from(input(status = SentryStatus.ON, socPercent = 62f))

        assertEquals("运行中", view.heroTitle)
        assertEquals("检测到哨兵模式被关闭后，自动向车机申请重新开启。", view.heroSubtitle)
        assertEquals(HeroIcon.SYNC, view.heroIcon)
        assertTrue(view.showCards)
        assertFalse("运行中不显示恢复按钮", view.showResume)
        assertEquals("已开启", view.sentry.label)
        assertEquals(FactTone.ON, view.sentry.tone)
    }

    @Test
    fun cardsRequireBothTheSwitchAndTheChannel() {
        assertTrue(WatchingView.from(input(enabled = true, linked = true)).showCards)
        assertFalse(WatchingView.from(input(enabled = true, linked = false)).showCards)
        assertFalse(WatchingView.from(input(enabled = false, linked = true)).showCards)
    }

    // ---- 电量三种文案 ----

    @Test
    fun socSubtitleCoversUnavailableBelowAndAboveThreshold() {
        val unavailable = WatchingView.from(input(socPercent = null))
        assertEquals("—", unavailable.socLabel)
        assertEquals("读不到", unavailable.socSubtitle)
        assertFalse(unavailable.socWarn)

        val below = WatchingView.from(input(socPercent = 18.5f, gateThreshold = 20))
        assertEquals("18.5%", below.socLabel)
        assertEquals("低于阈值 20%", below.socSubtitle)
        assertTrue(below.socWarn)

        val above = WatchingView.from(input(socPercent = 62f, gateThreshold = 20))
        assertEquals("62%", above.socLabel)
        assertEquals("高于阈值 20%", above.socSubtitle)
        assertFalse(above.socWarn)
    }

    // ---- socFraction：原始电量透传（0f–1f），界面画条只认它、不从文案反解析 ----

    @Test
    fun socFractionIsPercentDividedBy100() {
        val view = WatchingView.from(input(socPercent = 62f))

        assertEquals(0.62f, view.socFraction)
    }

    @Test
    fun socFractionIsNullWhenSocUnavailable() {
        val view = WatchingView.from(input(socPercent = null))

        assertNull(view.socFraction)
        assertEquals("—", view.socLabel)
        assertEquals("读不到", view.socSubtitle)
    }

    @Test
    fun socFractionKeepsValidZeroPercent() {
        val view = WatchingView.from(input(socPercent = 0f))

        assertNotNull("有效的 0% 不是读不到", view.socFraction)
        assertEquals(0f, view.socFraction)
        assertEquals("0%", view.socLabel)
    }

    @Test
    fun socFractionKeepsDecimalPercent() {
        val view = WatchingView.from(input(socPercent = 18.5f, gateThreshold = 20))

        assertEquals(0.185f, view.socFraction)
    }

    @Test
    fun socFractionPresentWhenGateIsOff() {
        val view = WatchingView.from(
            input(socPercent = 18f, gateThreshold = 20, gateEnabled = false),
        )

        assertEquals(0.18f, view.socFraction)
        assertEquals("低电量保护已关闭", view.socSubtitle)
        assertFalse(view.socWarn)
    }

    @Test
    fun socFractionIsNullWhenDisabledEvenWithSoc() {
        val view = WatchingView.from(input(enabled = false, socPercent = 62f))

        assertNull(view.socFraction)
        assertEquals("—", view.socLabel)
    }

    @Test
    fun sentryFactCoversOnOffAndUnknown() {
        assertEquals(FactTone.ON, WatchingView.from(input(status = SentryStatus.ON)).sentry.tone)
        assertEquals("已关闭", WatchingView.from(input(status = SentryStatus.OFF)).sentry.label)
        assertEquals(
            FactTone.OFF,
            WatchingView.from(input(status = SentryStatus.OFF)).sentry.tone,
        )
        val unknown = WatchingView.from(input(status = SentryStatus.UNKNOWN))
        assertEquals("状态未知", unknown.sentry.label)
        assertEquals(FactTone.UNKNOWN, unknown.sentry.tone)
    }

    // ---- 两张统计卡：文案由 ViewModel 用 RearmStats 算好，展示模型只透传 ----

    @Test
    fun rearmStatCardsPassTheFormattedTextThrough() {
        val view = WatchingView.from(
            input().copy(
                lastRearmLabel = "15:12",
                lastRearmSubtitle = "整车已接受",
                todayCountLabel = "3 次",
                todayCountSubtitle = "全部成功",
            ),
        )

        assertEquals("15:12", view.lastRearmLabel)
        assertEquals("整车已接受", view.lastRearmSubtitle)
        assertEquals("3 次", view.todayCountLabel)
        assertEquals("全部成功", view.todayCountSubtitle)
    }

    @Test
    fun rearmStatCardsDefaultToTheEmptyState() {
        val view = WatchingView.from(input())

        assertEquals("—", view.lastRearmLabel)
        assertEquals("暂无记录", view.lastRearmSubtitle)
        assertEquals("0 次", view.todayCountLabel)
        assertEquals("今日暂无成功", view.todayCountSubtitle)
    }
}
