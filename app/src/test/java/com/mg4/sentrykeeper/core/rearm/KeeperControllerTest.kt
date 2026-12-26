package com.mg4.sentrykeeper.core.rearm

import com.mg4.sentrykeeper.core.dvr.DvrProtocol
import com.mg4.sentrykeeper.core.model.KeeperRuntime
import com.mg4.sentrykeeper.core.model.KeeperSettings
import com.mg4.sentrykeeper.core.model.SentryStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KeeperControllerTest {

    private class FakeChannel : SentryChannel {
        override var isConnected: Boolean = false
        private val stream = MutableSharedFlow<ChannelEvent>(extraBufferCapacity = 32)
        override val events: SharedFlow<ChannelEvent> = stream.asSharedFlow()

        var connectResult = true
        var status = SentryStatus.OFF
        var requestResult = RequestResult.BINDER
        val requestTimes = mutableListOf<Long>()
        var nowProvider: () -> Long = { 0L }

        override suspend fun connect(): Boolean {
            if (connectResult) isConnected = true
            return connectResult
        }

        override suspend fun requestOn(): RequestResult {
            requestTimes += nowProvider()
            return requestResult
        }

        override suspend fun readStatus(): Int = status

        override fun close() {
            isConnected = false
        }

        fun emit(event: ChannelEvent) {
            stream.tryEmit(event)
        }
    }

    private class FakeLog : LogSink {
        val logs = mutableListOf<String>()
        val records = mutableListOf<String>()
        val fields = mutableListOf<Pair<String, List<Pair<String, Any?>>>>()

        override fun log(message: String) {
            logs += message
        }

        override fun record(event: String, vararg extras: Pair<String, Any?>) {
            records += event
            fields += event to extras.toList()
        }
    }

    /** 脚本化的电量源：null / 越界 / 非有限都原样交出去，由控制器判合法。 */
    private class FakeSoc(var percent: Float? = null) : SocSource {
        var reads = 0
        var error: Throwable? = null

        override suspend fun readPercent(): Float? {
            reads++
            error?.let { throw it }
            return percent
        }
    }

    /** 统计出口的假实现：只记调用时刻，用来证明「只有回读确认才记一次」。 */
    private class FakeStats : RearmStatsSink {
        val calls = mutableListOf<Long>()

        override fun recordSuccess(atMillis: Long) {
            calls += atMillis
        }
    }

    private fun TestScope.create(
        channel: FakeChannel,
        settings: MutableStateFlow<KeeperSettings> = MutableStateFlow(
            KeeperSettings(),
        ),
        runtime: MutableStateFlow<KeeperRuntime> = MutableStateFlow(KeeperRuntime()),
        log: FakeLog = FakeLog(),
        soc: FakeSoc = FakeSoc(),
        interactive: Boolean = true,
        stats: RearmStatsSink = RearmStatsSink.Noop,
    ): KeeperController {
        channel.nowProvider = { testScheduler.currentTime }
        return KeeperController(
            channel = channel,
            socSource = soc,
            settings = settings,
            runtime = runtime,
            logger = log,
            scope = this,
            isInteractive = { interactive },
            now = { testScheduler.currentTime },
            stats = stats,
        )
    }

    @Test
    fun firesAtAbsoluteOffsetsAndClearsCountdown() = runTest {
        val channel = FakeChannel()
        // 不连核心服务：本用例只测轮次节奏，避开 attach 后 20s 的开机补开与巡检。
        channel.connectResult = false
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val controller = create(channel, runtime = runtime, log = log)

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()

        assertEquals(15_000L, runtime.value.nextAttemptAt)
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(listOf(15_000L), channel.requestTimes)

        advanceTimeBy(3_000)
        runCurrent()
        assertEquals(40_000L, runtime.value.nextAttemptAt)

        advanceTimeBy(22_000)
        runCurrent()
        assertEquals(40_000L, channel.requestTimes.last())

        advanceTimeBy(3_000)
        runCurrent()
        advanceTimeBy(37_000)
        runCurrent()
        advanceTimeBy(3_000)
        runCurrent()
        advanceTimeBy(67_000)
        runCurrent()
        advanceTimeBy(3_000)
        runCurrent()
        advanceTimeBy(147_000)
        runCurrent()

        assertEquals(
            listOf(15_000L, 40_000L, 80_000L, 150_000L, 300_000L),
            channel.requestTimes,
        )
        assertEquals(1, log.records.count { it == "episode_start" })
        controller.stop()
    }

    @Test
    fun onStatusCancelsRemainingAttempts() = runTest {
        val channel = FakeChannel()
        // 不连核心服务：本用例只测轮次节奏，避开 attach 后 20s 的开机补开与巡检。
        channel.connectResult = false
        val controller = create(channel)

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(10_000)
        runCurrent()

        channel.status = SentryStatus.ON
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.ON))
        runCurrent()
        advanceTimeBy(300_000)
        runCurrent()

        assertTrue(channel.requestTimes.isEmpty())
        controller.stop()
    }

    @Test
    fun verifyOffDoesNotStartAnotherEpisode() = runTest {
        val channel = FakeChannel()
        // 不连核心服务：本用例只测轮次节奏，避开 attach 后 20s 的开机补开与巡检。
        channel.connectResult = false
        val log = FakeLog()
        val controller = create(channel, log = log)

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        advanceTimeBy(3_000)
        runCurrent()

        assertEquals(1, channel.requestTimes.size)
        advanceTimeBy(200_000)
        runCurrent()
        assertEquals(1, log.records.count { it == "episode_start" })
        controller.stop()
    }

    @Test
    fun newOffReplacesOldGeneration() = runTest {
        val channel = FakeChannel()
        // 不连核心服务：本用例只测轮次节奏，避开 attach 后 20s 的开机补开与巡检。
        channel.connectResult = false
        val controller = create(channel)

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(10_000)
        runCurrent()

        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()

        assertEquals(listOf(25_000L), channel.requestTimes)
        controller.stop()
    }

    /** 屏幕熄灭不再有独立开关：10s 后仍为 OFF 就补一轮。 */
    @Test
    fun screenOffStartsEpisodeAfterTenSeconds() = runTest {
        val channel = FakeChannel()
        // 不连核心服务：本用例只测「屏幕熄灭」这个触发源，避开 attach 后 20s 的开机补开与巡检。
        channel.connectResult = false
        val controller = create(channel)

        controller.start()
        runCurrent()
        // 先让运行态知道哨兵是关的（真实环境里这来自 attach 的读数）
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        // 没有屏幕熄灭时这一轮会在 15s 出枪；熄灭把它改写成 10s 后重开一轮，于是 25s 才出枪
        controller.onScreenOff()
        advanceTimeBy(10_000)
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()

        assertEquals(listOf(25_000L), channel.requestTimes)
        controller.stop()
    }

    @Test
    fun bootRequestRunsTwentySecondsAfterAttach() = runTest {
        val channel = FakeChannel()
        channel.status = SentryStatus.ON
        val controller = create(channel)

        controller.start()
        runCurrent()
        advanceTimeBy(20_001)
        runCurrent()

        assertEquals(listOf(20_000L), channel.requestTimes)
        controller.stop()
    }

    private suspend fun TestScope.playQuickCycle(channel: FakeChannel) {
        channel.status = SentryStatus.OFF
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        channel.status = SentryStatus.ON
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.ON))
        runCurrent()
    }

    @Test
    fun threeQuickOffsAfterRearmPause() = runTest {
        val channel = FakeChannel()
        // 不连核心服务：本用例只测轮次节奏，避开 attach 后 20s 的开机补开与巡检。
        channel.connectResult = false
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val controller = create(channel, runtime = runtime, log = log)

        controller.start()
        runCurrent()

        repeat(2) { playQuickCycle(channel) }
        advanceTimeBy(10_000)
        runCurrent()
        // 第 3 次「补开后 10 秒又被关」→ 判定连续无效，暂停
        playQuickCycle(channel)
        advanceTimeBy(5_000)
        runCurrent()
        channel.status = SentryStatus.OFF
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()

        assertTrue(runtime.value.paused)
        assertEquals("unstable", runtime.value.pauseReason)
        assertEquals(1, log.records.count { it == "rearm_pause" })
        assertEquals(3, log.records.count { it == "rearm_unstable" })

        val sends = channel.requestTimes.size
        advanceTimeBy(300_000)
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(300_000)
        runCurrent()
        assertEquals(sends, channel.requestTimes.size)
        controller.stop()
    }

    @Test
    fun tooManyRearmsInWindowPause() = runTest {
        val channel = FakeChannel()
        // 不连核心服务：本用例只测轮次节奏，避开 attach 后 20s 的开机补开与巡检。
        channel.connectResult = false
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val controller = create(channel, runtime = runtime, log = log)

        controller.start()
        runCurrent()

        // 30 分钟内补开成功 4 次，每次保持 70 秒（不触发“无效”计数）
        repeat(4) {
            playQuickCycle(channel)
            advanceTimeBy(70_000)
            runCurrent()
        }
        assertEquals(4, channel.requestTimes.size)

        // 第 5 次关 → 频率超限，暂停
        channel.status = SentryStatus.OFF
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()

        assertTrue(runtime.value.paused)
        assertEquals("frequency", runtime.value.pauseReason)
        val sends = channel.requestTimes.size
        advanceTimeBy(600_000)
        runCurrent()
        assertEquals(sends, channel.requestTimes.size)
        controller.stop()
    }

    @Test
    fun manualResumeClearsPauseAndRetries() = runTest {
        val channel = FakeChannel()
        // 不连核心服务：本用例只测轮次节奏，避开 attach 后 20s 的开机补开与巡检。
        channel.connectResult = false
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val controller = create(channel, runtime = runtime, log = log)

        controller.start()
        runCurrent()
        // 连续三轮「补开成功 → 5 秒后又被关」，触发暂停
        repeat(3) {
            channel.status = SentryStatus.ON
            channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.ON))
            runCurrent()
            advanceTimeBy(5_000)
            runCurrent()
            channel.status = SentryStatus.OFF
            channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
            runCurrent()
        }
        assertTrue(runtime.value.paused)

        val before = channel.requestTimes.size
        channel.status = SentryStatus.OFF
        controller.resumeRearm()
        runCurrent()
        assertFalse(runtime.value.paused)
        assertEquals(1, log.records.count { it == "rearm_resume" })

        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(before + 1, channel.requestTimes.size)
        controller.stop()
    }

    @Test
    fun pollReadsSocIntoRuntime() = runTest {
        val channel = FakeChannel()
        val runtime = MutableStateFlow(KeeperRuntime())
        val soc = FakeSoc(percent = 62f)
        val controller = create(channel, runtime = runtime, soc = soc)

        controller.start()
        runCurrent()
        advanceTimeBy(8_000)
        runCurrent()

        assertEquals(62f, runtime.value.socPercent)
        assertEquals(8_000L, runtime.value.socReadAt)
        controller.stop()
    }

    @Test
    fun unavailableSocIsRecordedOnceAndDoesNotChangeRearmCadence() = runTest {
        val channel = FakeChannel()
        // 不连核心服务：本用例只测轮次节奏，避开 attach 后 20s 的开机补开与巡检。
        channel.connectResult = false
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val soc = FakeSoc(percent = null)
        val controller = create(channel, runtime = runtime, log = log, soc = soc)

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(310_000)
        runCurrent()

        assertNull(runtime.value.socPercent)
        assertNull(runtime.value.socReadAt)
        assertEquals(1, log.records.count { it == "soc_unavailable" })
        assertEquals(
            listOf(15_000L, 40_000L, 80_000L, 150_000L, 300_000L),
            channel.requestTimes,
        )
        controller.stop()
    }

    @Test
    fun socClearsWhenReadingStopsWorking() = runTest {
        val channel = FakeChannel()
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val soc = FakeSoc(percent = 62f)
        val controller = create(channel, runtime = runtime, log = log, soc = soc)

        controller.start()
        runCurrent()
        advanceTimeBy(8_000)
        runCurrent()
        assertEquals(62f, runtime.value.socPercent)

        soc.percent = null
        advanceTimeBy(60_000)
        runCurrent()

        assertNull(runtime.value.socPercent)
        assertNull(runtime.value.socReadAt)
        assertEquals(1, log.records.count { it == "soc_unavailable" })
        controller.stop()
    }

    @Test
    fun outOfRangeOrNonFiniteSocIsUnavailable() = runTest {
        val invalid = listOf(-1f, 101f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)
        invalid.forEach { value ->
            val channel = FakeChannel()
            val runtime = MutableStateFlow(KeeperRuntime())
            val log = FakeLog()
            val controller = create(
                channel,
                runtime = runtime,
                log = log,
                soc = FakeSoc(percent = value),
            )

            controller.start()
            runCurrent()
            advanceTimeBy(8_000)
            runCurrent()

            assertNull("读数 $value 应当当作读不到", runtime.value.socPercent)
            assertEquals("读数 $value 应当记一条事件", 1, log.records.count { it == "soc_unavailable" })
            controller.stop()
        }
    }

    @Test
    fun zeroSocIsAValidReading() = runTest {
        val channel = FakeChannel()
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val controller = create(channel, runtime = runtime, log = log, soc = FakeSoc(percent = 0f))

        controller.start()
        runCurrent()
        advanceTimeBy(8_000)
        runCurrent()

        assertEquals(0f, runtime.value.socPercent)
        assertEquals(8_000L, runtime.value.socReadAt)
        assertEquals(0, log.records.count { it == "soc_unavailable" })
        controller.stop()
    }

    @Test
    fun socSourceExceptionIsUnavailable() = runTest {
        val channel = FakeChannel()
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val soc = FakeSoc()
        soc.error = IllegalStateException("binder dead")
        val controller = create(channel, runtime = runtime, log = log, soc = soc)

        controller.start()
        runCurrent()
        advanceTimeBy(8_000)
        runCurrent()

        assertNull(runtime.value.socPercent)
        assertEquals(1, log.records.count { it == "soc_unavailable" })
        controller.stop()
    }

    @Test
    fun socReadingIsReusedForFiveMinutesThenReadAgain() = runTest {
        val channel = FakeChannel()
        // 不连核心服务：巡检不刷新电量，只观察「判定前读一次」这条路径
        channel.connectResult = false
        val runtime = MutableStateFlow(KeeperRuntime())
        val soc = FakeSoc(percent = 62f)
        val controller = create(channel, runtime = runtime, soc = soc)

        controller.start()
        runCurrent()
        // 第一轮：判定前读一次，之后同一轮的每次下发都复用
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        assertEquals(1, soc.reads)
        assertEquals(62f, runtime.value.socPercent)

        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(1, channel.requestTimes.size)
        assertEquals("同一轮的下发复用 5 分钟内的读数", 1, soc.reads)

        // 结束本轮，2 分钟后再来一轮：读数还在有效期内
        channel.status = SentryStatus.ON
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.ON))
        runCurrent()
        advanceTimeBy(120_000)
        runCurrent()
        channel.status = SentryStatus.OFF
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        assertEquals("5 分钟内的读数复用缓存", 1, soc.reads)

        // 再等 200 秒：累计超过 5 分钟，下一轮判定要重读
        advanceTimeBy(200_000)
        runCurrent()
        channel.status = SentryStatus.ON
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.ON))
        runCurrent()
        channel.status = SentryStatus.OFF
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        assertEquals("超过 5 分钟重读", 2, soc.reads)
        controller.stop()
    }

    // ---- 低电量闸门（票 02）----

    @Test
    fun lowSocBlocksEpisodeWithoutPausing() = runTest {
        val channel = FakeChannel()
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val controller = create(
            channel,
            runtime = runtime,
            log = log,
            soc = FakeSoc(percent = 18f),
        )

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()

        // 拦截时运行态要有「被拦」标志与界面需要的电量字段
        assertTrue(runtime.value.gateBlocked)
        assertEquals(18f, runtime.value.socPercent)
        assertEquals(0L, runtime.value.socReadAt)

        advanceTimeBy(15_000)
        runCurrent()

        assertTrue("低电量时一次都不下发", channel.requestTimes.isEmpty())
        assertFalse("拦截不进入暂停", runtime.value.paused)
        assertEquals("不开轮次", 0, log.records.count { it == "episode_start" })
        assertEquals(1, log.records.count { it == "gate_skip" })
        assertEquals(1, log.records.count { it == "episode_end" })
        assertTrue(
            "日志顺序照预览：gate_skip 在 episode_end 之前",
            log.records.indexOf("gate_skip") < log.records.indexOf("episode_end"),
        )
        controller.stop()
    }

    @Test
    fun socAboveThresholdKeepsRearmCadence() = runTest {
        val channel = FakeChannel()
        // 不连核心服务：本用例只测轮次节奏，避开 attach 后 20s 的开机补开与巡检。
        channel.connectResult = false
        val runtime = MutableStateFlow(KeeperRuntime())
        val controller = create(channel, runtime = runtime, soc = FakeSoc(percent = 62f))

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(310_000)
        runCurrent()

        assertEquals(
            listOf(15_000L, 40_000L, 80_000L, 150_000L, 300_000L),
            channel.requestTimes,
        )
        assertFalse(runtime.value.gateBlocked)
        controller.stop()
    }

    @Test
    fun unavailableSocFailsOpen() = runTest {
        val channel = FakeChannel()
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val controller = create(channel, runtime = runtime, log = log, soc = FakeSoc(percent = null))

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()

        assertEquals(listOf(15_000L), channel.requestTimes)
        assertEquals(1, log.records.count { it == "soc_unavailable" })
        assertEquals("读不到不算拦截", 0, log.records.count { it == "gate_skip" })
        assertFalse(runtime.value.gateBlocked)
        controller.stop()
    }

    @Test
    fun outOfRangeSocFailsOpen() = runTest {
        val invalid = listOf(-1f, 101f, Float.NaN, Float.POSITIVE_INFINITY)
        invalid.forEach { value ->
            val channel = FakeChannel()
            val runtime = MutableStateFlow(KeeperRuntime())
            val log = FakeLog()
            val controller = create(
                channel,
                runtime = runtime,
                log = log,
                soc = FakeSoc(percent = value),
            )

            val emitAt = testScheduler.currentTime
            controller.start()
            runCurrent()
            channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
            runCurrent()
            advanceTimeBy(15_000)
            runCurrent()

            assertEquals(
                "读数 $value 应当照常补开",
                listOf(emitAt + 15_000L),
                channel.requestTimes,
            )
            assertEquals("读数 $value 不算拦截", 0, log.records.count { it == "gate_skip" })
            assertFalse(runtime.value.gateBlocked)
            assertNull(runtime.value.socPercent)
            controller.stop()
        }
    }

    @Test
    fun gateKeepsBlockingUntilSocReachesThresholdPlusThree() = runTest {
        val channel = FakeChannel()
        // 不连核心服务：巡检不刷新电量，只看闸门判定自己的读取
        channel.connectResult = false
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val soc = FakeSoc(percent = 19f)
        val controller = create(channel, runtime = runtime, log = log, soc = soc)

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertTrue("跌破阈值即拦", channel.requestTimes.isEmpty())
        assertTrue(runtime.value.gateBlocked)

        soc.percent = 22f
        advanceTimeBy(301_000)
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertTrue("阈值 + 2 仍然拦", channel.requestTimes.isEmpty())
        assertTrue(runtime.value.gateBlocked)

        soc.percent = 23f
        advanceTimeBy(301_000)
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals("阈值 + 3 才放行", 1, channel.requestTimes.size)
        assertFalse(runtime.value.gateBlocked)
        assertEquals("同一段连续拦截只记一条", 1, log.records.count { it == "gate_skip" })
        controller.stop()
    }

    /** 自动路径被拦时同样不下发，并把电量 / 阈值 / 原因写进 `gate_skip`。 */
    @Test
    fun gateSkipEventCarriesSocThresholdAndReason() = runTest {
        val channel = FakeChannel()
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val controller = create(channel, runtime = runtime, log = log, soc = FakeSoc(percent = 18f))

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        // 推到 15s 那一枪：判定点会再判一次，仍然不下发
        advanceTimeBy(15_000)
        runCurrent()

        assertTrue("低电量一次都不下发", channel.requestTimes.isEmpty())
        assertTrue(runtime.value.gateBlocked)
        assertEquals(0, log.records.count { it == "attempt_send" })
        assertEquals(1, log.records.count { it == "gate_skip" })
        assertFalse("拦截不进入暂停", runtime.value.paused)
        assertEquals(0, log.records.count { it == "rearm_pause" })

        val gate = log.fields.single { it.first == "gate_skip" }.second.toMap()
        assertEquals("事件要带电量", 18f, gate["soc"])
        assertEquals("事件要带阈值", 20, gate["threshold"])
        assertEquals("低电量", gate["reason"])
        controller.stop()
    }

    @Test
    fun loweringThresholdBelowCurrentSocReleasesNextJudgement() = runTest {
        val channel = FakeChannel()
        // 不连核心服务：本用例只测轮次节奏，避开 attach 后 20s 的开机补开与巡检。
        channel.connectResult = false
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val settings = MutableStateFlow(KeeperSettings())
        val controller = create(
            channel,
            settings = settings,
            runtime = runtime,
            log = log,
            soc = FakeSoc(percent = 18f),
        )

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertTrue(channel.requestTimes.isEmpty())
        assertTrue(runtime.value.gateBlocked)

        settings.value = settings.value.copy(gateThreshold = 15)
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()

        assertEquals("阈值调低后下一次判定立即放行", 1, channel.requestTimes.size)
        assertFalse(runtime.value.gateBlocked)
        assertEquals("阈值变更也要被监听", 1, log.records.count { it == "pref_change" })
        controller.stop()
    }

    @Test
    fun sustainedGateBlockRecordsGateSkipOnce() = runTest {
        val channel = FakeChannel()
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val controller = create(channel, runtime = runtime, log = log, soc = FakeSoc(percent = 18f))

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        // 巡检每 60s 会续轮重判：事件日志不许每轮刷一条
        advanceTimeBy(600_000)
        runCurrent()

        assertTrue(channel.requestTimes.isEmpty())
        assertEquals("一段连续拦截只记一条 gate_skip", 1, log.records.count { it == "gate_skip" })
        assertEquals("episode_end 也不刷屏", 1, log.records.count { it == "episode_end" })
        assertTrue(runtime.value.gateBlocked)
        controller.stop()
    }

    @Test
    fun gateBlockingDoesNotCountAsFailedRearmAndPauseStillWorks() = runTest {
        val channel = FakeChannel()
        channel.connectResult = false
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val soc = FakeSoc(percent = 18f)
        val controller = create(channel, runtime = runtime, log = log, soc = soc)

        controller.start()
        runCurrent()

        repeat(3) {
            channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
            runCurrent()
            advanceTimeBy(60_000)
            runCurrent()
        }

        assertTrue("低电量期间不下发", channel.requestTimes.isEmpty())
        assertFalse("拦截不暂停", runtime.value.paused)
        assertEquals("不累计补开无效", 0, log.records.count { it == "rearm_unstable" })
        assertEquals(1, log.records.count { it == "gate_skip" })

        // 电量回升：闸门放行；失败保护仍按既有规则生效
        soc.percent = 30f
        advanceTimeBy(200_000)
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(1, channel.requestTimes.size)
        assertFalse(runtime.value.gateBlocked)

        repeat(3) {
            channel.status = SentryStatus.ON
            channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.ON))
            runCurrent()
            advanceTimeBy(5_000)
            runCurrent()
            channel.status = SentryStatus.OFF
            channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
            runCurrent()
        }

        assertTrue(runtime.value.paused)
        assertEquals("unstable", runtime.value.pauseReason)
        controller.stop()
    }

    // ---- 闸门状态重算（评审修复：状态与判定分开、阈值变化重置滞回）----

    /**
     * 分 P1：电量刷新（巡检）之后立刻重算闸门状态——只更新运行态，不判定、不下发、不写 gate_skip。
     * 界面的「已暂停（低电量）」靠这一格跟着读数走。
     */
    @Test
    fun pollRefreshRecomputesGateStateWithoutJudging() = runTest {
        val channel = FakeChannel()
        channel.status = SentryStatus.ON // 状态是开，别让 attach / 巡检触发轮次
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val soc = FakeSoc(percent = 18f)
        val controller = create(channel, runtime = runtime, log = log, soc = soc)

        controller.start()
        runCurrent()
        advanceTimeBy(8_000)
        runCurrent()

        assertTrue("巡检读到低电量就把闸门状态置上", runtime.value.gateBlocked)
        assertEquals(18f, runtime.value.socPercent)
        assertEquals(8_000L, runtime.value.socReadAt)
        assertEquals("重算不是判定：不写 gate_skip", 0, log.records.count { it == "gate_skip" })
        assertTrue("重算不下发", channel.requestTimes.isEmpty())

        soc.percent = null
        advanceTimeBy(60_000)
        runCurrent()

        assertNull(runtime.value.socPercent)
        assertFalse("读不到就 fail-open，界面立刻解除拦截", runtime.value.gateBlocked)
        assertEquals(1, log.records.count { it == "soc_unavailable" })
        controller.stop()
    }

    /** 分 P1：阈值一拖到当前电量之上就立刻拦截，下一轮直接不开。 */
    @Test
    fun raisingThresholdAboveSocBlocksImmediately() = runTest {
        val channel = FakeChannel()
        // 不连核心服务：排除巡检刷新，只看「设置变化」这条重算路径
        channel.connectResult = false
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val settings = MutableStateFlow(KeeperSettings())
        val controller = create(
            channel,
            settings = settings,
            runtime = runtime,
            log = log,
            soc = FakeSoc(percent = 22f),
        )

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals("阈值 20%、电量 22%：照常下发", 1, channel.requestTimes.size)
        assertFalse(runtime.value.gateBlocked)

        settings.value = settings.value.copy(gateThreshold = 25)
        runCurrent()

        assertTrue("阈值一拖到电量之上就立刻拦截（不等下一次判定）", runtime.value.gateBlocked)
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals("下一轮随即被拦，不再下发", 1, channel.requestTimes.size)
        assertEquals(1, log.records.count { it == "gate_skip" })
        controller.stop()
    }

    /**
     * 分 P2：阈值被调低到当前电量以下后立刻放行。
     * 电量 16、阈值 20 → 拦；阈值改 15 → 立刻放行（16 并不满足旧的滞回放行线 15 + 3，只有重置滞回才放行）。
     */
    @Test
    fun loweringThresholdBelowSocReleasesImmediately() = runTest {
        val channel = FakeChannel()
        channel.connectResult = false
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val settings = MutableStateFlow(KeeperSettings())
        val controller = create(
            channel,
            settings = settings,
            runtime = runtime,
            log = log,
            soc = FakeSoc(percent = 16f),
        )

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertTrue("电量 16% 低于阈值 20%：拦", runtime.value.gateBlocked)
        assertTrue(channel.requestTimes.isEmpty())

        settings.value = settings.value.copy(gateThreshold = 15)
        runCurrent()

        assertFalse("阈值一调低就立刻放行，不等下一次判定", runtime.value.gateBlocked)
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals("放行后下一轮照常下发", 1, channel.requestTimes.size)
        assertFalse(runtime.value.gateBlocked)
        controller.stop()
    }

    /** 闸门关掉 = 电量不再影响补开（低电量也照常下发）。 */
    @Test
    fun gateDisabledRearmsNormally() = runTest {
        val channel = FakeChannel()
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val settings = MutableStateFlow(
            KeeperSettings(gateEnabled = false),
        )
        val controller = create(
            channel,
            settings = settings,
            runtime = runtime,
            log = log,
            soc = FakeSoc(percent = 18f),
        )

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()

        assertEquals("闸门关掉：低电量照常补开", listOf(15_000L), channel.requestTimes)
        assertFalse(runtime.value.gateBlocked)
        assertEquals(0, log.records.count { it == "gate_skip" })
        controller.stop()
    }

    /** 分 P6：电量源用异常表达「读不到」时，原因要进事件，不能只剩一个 null。 */
    @Test
    fun socUnavailableEventKeepsCauseText() = runTest {
        val channel = FakeChannel()
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val soc = FakeSoc()
        soc.error = SecurityException("DEVICE_GET 未授予")
        val controller = create(channel, runtime = runtime, log = log, soc = soc)

        controller.start()
        runCurrent()
        advanceTimeBy(8_000)
        runCurrent()

        val err = log.fields.single { it.first == "soc_unavailable" }.second.toMap()["err"]
        assertTrue("事件要带原因文本，实际：$err", err is String && err.contains("DEVICE_GET 未授予"))
        controller.stop()
    }

    // ---- 补开统计：只有回读确认「整车已接受」才算成功 ----

    @Test
    fun acceptedReadbackCountsOneSuccess() = runTest {
        val channel = FakeChannel()
        // 不连核心服务：只走「OFF → 15s 下发 → 回读」这条路径，避开 attach 的开机补开。
        channel.connectResult = false
        val stats = FakeStats()
        val controller = create(channel, stats = stats)

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(listOf(15_000L), channel.requestTimes)

        // 下发 3 秒后回读为「开」= 整车已接受
        channel.status = SentryStatus.ON
        advanceTimeBy(3_000)
        runCurrent()

        assertEquals("回读确认记一次，时刻用控制器自己的时间源", listOf(18_000L), stats.calls)
        controller.stop()
    }

    @Test
    fun rejectedReadbackDoesNotCountSuccess() = runTest {
        val channel = FakeChannel()
        channel.connectResult = false
        val stats = FakeStats()
        val controller = create(channel, stats = stats)

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        advanceTimeBy(3_000)
        runCurrent() // 回读仍是关：整车拒绝

        assertEquals("请求确实发出去了", 1, channel.requestTimes.size)
        assertTrue("没被接受就不记统计", stats.calls.isEmpty())
        controller.stop()
    }

    @Test
    fun failedRequestDoesNotCountSuccess() = runTest {
        val channel = FakeChannel()
        channel.connectResult = false
        channel.requestResult = RequestResult.FAILED
        val stats = FakeStats()
        val controller = create(channel, stats = stats)

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        advanceTimeBy(3_000)
        runCurrent()

        assertEquals(1, channel.requestTimes.size)
        assertTrue("请求失败不记统计", stats.calls.isEmpty())
        controller.stop()
    }

    @Test
    fun statusOnFromAttachCallbackAndPollDoesNotCount() = runTest {
        val channel = FakeChannel()
        channel.status = SentryStatus.ON
        val stats = FakeStats()
        val controller = create(channel, stats = stats)

        controller.start()
        runCurrent() // attach 读到开
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.ON))
        runCurrent() // 回调读到开
        advanceTimeBy(8_000)
        runCurrent() // 巡检读到开（状态没变，不重复 observe）

        assertTrue("attach / 回调 / 巡检读到的 ON 不是补开成功", stats.calls.isEmpty())
        assertTrue("没有下发就不该有请求", channel.requestTimes.isEmpty())
        controller.stop()
    }

    @Test
    fun stopCancelsEverything() = runTest {
        val channel = FakeChannel()
        val controller = create(channel)

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()
        controller.stop()

        advanceTimeBy(300_000)
        runCurrent()
        assertTrue(channel.requestTimes.isEmpty())
    }
}
