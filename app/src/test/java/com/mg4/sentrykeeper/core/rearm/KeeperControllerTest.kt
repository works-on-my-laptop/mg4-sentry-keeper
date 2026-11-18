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

        override fun log(message: String) {
            logs += message
        }

        override fun record(event: String, vararg extras: Pair<String, Any?>) {
            records += event
        }
    }

    private fun TestScope.create(
        channel: FakeChannel,
        settings: MutableStateFlow<KeeperSettings> = MutableStateFlow(
            KeeperSettings(rearmOnBoot = false),
        ),
        runtime: MutableStateFlow<KeeperRuntime> = MutableStateFlow(KeeperRuntime()),
        log: FakeLog = FakeLog(),
        interactive: Boolean = true,
    ): KeeperController {
        channel.nowProvider = { testScheduler.currentTime }
        return KeeperController(
            channel = channel,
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
