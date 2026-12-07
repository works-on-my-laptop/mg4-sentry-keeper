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

    private fun TestScope.create(
        channel: FakeChannel,
        settings: MutableStateFlow<KeeperSettings> = MutableStateFlow(
            KeeperSettings(rearmOnBoot = false),
        ),
        runtime: MutableStateFlow<KeeperRuntime> = MutableStateFlow(KeeperRuntime()),
        log: FakeLog = FakeLog(),
        soc: FakeSoc = FakeSoc(),
        interactive: Boolean = true,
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
        )
    }

    @Test
    fun firesAtAbsoluteOffsetsAndClearsCountdown() = runTest {
        val channel = FakeChannel()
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

    @Test
    fun autoRearmOffSkipsEpisode() = runTest {
        val channel = FakeChannel()
        val settings = MutableStateFlow(
            KeeperSettings(autoRearm = false, rearmOnBoot = false),
        )
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val controller = create(channel, settings = settings, runtime = runtime, log = log)

        controller.start()
        runCurrent()
        channel.emit(ChannelEvent.Status(DvrProtocol.SW_MAIN, SentryStatus.OFF))
        runCurrent()

        assertTrue(channel.requestTimes.isEmpty())
        assertNull(runtime.value.nextAttemptAt)
        assertTrue(log.records.contains("episode_skip"))
        controller.stop()
    }

    @Test
    fun screenOffStartsEpisodeAfterTenSeconds() = runTest {
        val channel = FakeChannel()
        channel.isConnected = false
        val controller = create(channel)

        controller.start()
        runCurrent()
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
        val settings = MutableStateFlow(KeeperSettings(rearmOnBoot = true))
        val controller = create(channel, settings = settings)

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
        // 不连核心服务：巡检不刷新电量，只观察「下发前读一次」这条路径
        channel.connectResult = false
        val runtime = MutableStateFlow(KeeperRuntime())
        val soc = FakeSoc(percent = 62f)
        val controller = create(channel, runtime = runtime, soc = soc)

        controller.start()
        runCurrent()
        controller.requestManual()
        runCurrent()
        assertEquals(1, soc.reads)
        assertEquals(62f, runtime.value.socPercent)

        advanceTimeBy(120_000)
        runCurrent()
        controller.requestManual()
        runCurrent()
        assertEquals("5 分钟内的读数复用缓存", 1, soc.reads)

        advanceTimeBy(200_000)
        runCurrent()
        controller.requestManual()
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
        controller.requestManual()
        runCurrent()
        assertTrue("跌破阈值即拦", channel.requestTimes.isEmpty())
        assertTrue(runtime.value.gateBlocked)

        soc.percent = 22f
        advanceTimeBy(301_000)
        runCurrent()
        controller.requestManual()
        runCurrent()
        assertTrue("阈值 + 2 仍然拦", channel.requestTimes.isEmpty())
        assertTrue(runtime.value.gateBlocked)

        soc.percent = 23f
        advanceTimeBy(301_000)
        runCurrent()
        controller.requestManual()
        runCurrent()
        assertEquals("阈值 + 3 才放行", 1, channel.requestTimes.size)
        assertFalse(runtime.value.gateBlocked)
        assertEquals("同一段连续拦截只记一条", 1, log.records.count { it == "gate_skip" })
        controller.stop()
    }

    @Test
    fun manualRequestIsBlockedByLowSoc() = runTest {
        val channel = FakeChannel()
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val controller = create(channel, runtime = runtime, log = log, soc = FakeSoc(percent = 18f))

        controller.start()
        runCurrent()
        controller.requestManual()
        runCurrent()

        assertTrue("手动入口同样不下发", channel.requestTimes.isEmpty())
        assertTrue(runtime.value.gateBlocked)
        assertEquals(0, log.records.count { it == "attempt_send" })
        assertEquals(1, log.records.count { it == "gate_skip" })

        val gate = log.fields.single { it.first == "gate_skip" }.second.toMap()
        assertEquals("事件要带电量", 18f, gate["soc"])
        assertEquals("事件要带阈值", 20, gate["threshold"])
        assertEquals("低电量", gate["reason"])
        controller.stop()
    }

    @Test
    fun loweringThresholdBelowCurrentSocReleasesNextJudgement() = runTest {
        val channel = FakeChannel()
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val settings = MutableStateFlow(KeeperSettings(rearmOnBoot = false))
        val controller = create(
            channel,
            settings = settings,
            runtime = runtime,
            log = log,
            soc = FakeSoc(percent = 18f),
        )

        controller.start()
        runCurrent()
        controller.requestManual()
        runCurrent()
        assertTrue(channel.requestTimes.isEmpty())
        assertTrue(runtime.value.gateBlocked)

        settings.value = settings.value.copy(gateThreshold = 15)
        runCurrent()
        controller.requestManual()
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
        controller.requestManual()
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
     * 界面的「已拦截」与手动按钮的置灰都靠这一格跟着读数走。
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

    /** 分 P1：阈值一拖到当前电量之上就立刻拦截，手动入口随即被拦。 */
    @Test
    fun raisingThresholdAboveSocBlocksImmediately() = runTest {
        val channel = FakeChannel()
        // 不连核心服务：排除巡检刷新，只看「设置变化」这条重算路径
        channel.connectResult = false
        val runtime = MutableStateFlow(KeeperRuntime())
        val log = FakeLog()
        val settings = MutableStateFlow(KeeperSettings(rearmOnBoot = false))
        val controller = create(
            channel,
            settings = settings,
            runtime = runtime,
            log = log,
            soc = FakeSoc(percent = 22f),
        )

        controller.start()
        runCurrent()
        controller.requestManual()
        runCurrent()
        assertEquals("阈值 20%、电量 22%：照常下发", 1, channel.requestTimes.size)
        assertFalse(runtime.value.gateBlocked)

        settings.value = settings.value.copy(gateThreshold = 25)
        runCurrent()

        assertTrue("阈值一拖到电量之上就立刻拦截（不等下一次判定）", runtime.value.gateBlocked)
        controller.requestManual()
        runCurrent()
        assertEquals("手动入口随即被拦", 1, channel.requestTimes.size)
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
        val settings = MutableStateFlow(KeeperSettings(rearmOnBoot = false))
        val controller = create(
            channel,
            settings = settings,
            runtime = runtime,
            log = log,
            soc = FakeSoc(percent = 16f),
        )

        controller.start()
        runCurrent()
        controller.requestManual()
        runCurrent()
        assertTrue("电量 16% 低于阈值 20%：拦", runtime.value.gateBlocked)
        assertTrue(channel.requestTimes.isEmpty())

        settings.value = settings.value.copy(gateThreshold = 15)
        runCurrent()

        assertFalse("阈值一调低就立刻放行，不等下一次判定", runtime.value.gateBlocked)
        controller.requestManual()
        runCurrent()
        assertEquals("放行后下一次手动入口照常下发", 1, channel.requestTimes.size)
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
            KeeperSettings(rearmOnBoot = false, gateEnabled = false),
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
