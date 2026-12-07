package com.mg4.sentrykeeper.core.rearm

import com.mg4.sentrykeeper.core.dvr.DvrProtocol
import com.mg4.sentrykeeper.core.model.KeeperRuntime
import com.mg4.sentrykeeper.core.model.KeeperSettings
import com.mg4.sentrykeeper.core.model.SentryStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class KeeperController(
    private val channel: SentryChannel,
    private val socSource: SocSource,
    private val settings: StateFlow<KeeperSettings>,
    private val runtime: MutableStateFlow<KeeperRuntime>,
    private val logger: LogSink,
    private val scope: CoroutineScope,
    private val isInteractive: () -> Boolean,
    private val now: () -> Long = System::currentTimeMillis,
) {

    private var started = false
    private var generation = 0
    private var attempts = 0
    private var episodeStart = -1L
    private var lastAttemptAt = 0L

    // 失败保护（只在内存里，不持久化）：补开后很快又被关 = 无效轮次；窗口内补开次数过多也暂停。
    private var paused = false
    private var consecutiveUnstable = 0
    private var lastRearmSuccessAt = -1L
    private val recentSuccessAt = ArrayDeque<Long>()

    // 电量读数（只在内存里，不持久化）：null = 还没读过；界面只读运行态。
    private var lastSocOk: Boolean? = null
    private var socCheckedAt = -1L

    // 低电量闸门（滞回与去重都只在内存里）：粘滞的拦截状态 + 「一段连续拦截只记一条 gate_skip」。
    private var gateBlocked = false
    private var gateSkipRecorded = false

    private var attachJob: Job? = null
    private var pollJob: Job? = null
    private var eventsJob: Job? = null
    private var settingsJob: Job? = null
    private var episodeJob: Job? = null

    fun start() {
        if (started) return
        started = true
        paused = false
        consecutiveUnstable = 0
        lastRearmSuccessAt = -1L
        recentSuccessAt.clear()
        lastSocOk = null
        socCheckedAt = -1L
        gateBlocked = false
        gateSkipRecorded = false

        runtime.update {
            it.copy(
                running = true,
                linked = false,
                status = SentryStatus.UNKNOWN,
                lastSource = null,
                nextAttemptAt = null,
                attemptIndex = 0,
                paused = false,
                pauseReason = null,
                socPercent = null,
                socReadAt = null,
                gateBlocked = false,
            )
        }

        val current = settings.value
        logger.log(
            "服务启动，autoRearm=${current.autoRearm}" +
                " rearmOnBoot=${current.rearmOnBoot}" +
                " rearmOnScreenOff=${current.rearmOnScreenOff}",
        )

        eventsJob = scope.launch {
            channel.events.collect { handleEvent(it) }
        }
        settingsJob = scope.launch { observeSettings() }
        startAttach()
        pollJob = scope.launch { pollLoop() }
    }

    fun stop() {
        if (!started) return
        started = false

        attachJob?.cancel()
        pollJob?.cancel()
        eventsJob?.cancel()
        settingsJob?.cancel()
        episodeJob?.cancel()
        attachJob = null
        pollJob = null
        eventsJob = null
        settingsJob = null
        episodeJob = null

        runCatching { channel.close() }
        paused = false
        consecutiveUnstable = 0
        lastRearmSuccessAt = -1L
        recentSuccessAt.clear()
        lastSocOk = null
        socCheckedAt = -1L
        gateBlocked = false
        gateSkipRecorded = false
        runtime.update {
            it.copy(
                running = false,
                linked = false,
                status = SentryStatus.UNKNOWN,
                lastSource = null,
                nextAttemptAt = null,
                attemptIndex = 0,
                paused = false,
                pauseReason = null,
                socPercent = null,
                socReadAt = null,
                gateBlocked = false,
            )
        }
        logger.log("服务销毁")
    }

    fun requestManual() {
        if (!started) return
        scope.launch { requestOn("手动", 0) }
    }

    fun onScreenOff() {
        if (!started) return
        scope.launch {
            delay(10_000)
            if (!started) return@launch
            if (runtime.value.status == SentryStatus.OFF &&
                settings.value.rearmOnScreenOff &&
                settings.value.autoRearm
            ) {
                startEpisode("屏幕熄灭")
            }
        }
    }

    private suspend fun handleEvent(event: ChannelEvent) {
        when (event) {
            ChannelEvent.Disconnected -> {
                runtime.update { it.copy(linked = false) }
                logger.log("CoreServiceManager 断开")
                if (started) startAttach()
            }

            is ChannelEvent.Status -> {
                if (event.type == DvrProtocol.SW_MAIN) {
                    observe("callback", event.status)
                } else {
                    logger.log("子开关变化 type=${event.type} sts=${event.status}")
                    logger.record(
                        "sub_switch",
                        "type" to event.type,
                        "sts" to event.status,
                    )
                }
            }
        }
    }

    private fun startAttach() {
        attachJob?.cancel()
        attachJob = scope.launch {
            var retry = 0
            while (isActive && started && !channel.isConnected) {
                val connected = runCatching { channel.connect() }.getOrElse { t ->
                    logger.log("核心通道失败: $t")
                    false
                }
                if (connected) {
                    runtime.update { it.copy(linked = true) }
                    val status = runCatching { channel.readStatus() }.getOrElse {
                        SentryStatus.UNKNOWN
                    }
                    runtime.update {
                        it.copy(status = status, lastSource = "attach")
                    }
                    logger.log("当前哨兵主开关状态 = ${SentryStatus.name(status)}")

                    if (settings.value.rearmOnBoot) {
                        scope.launch {
                            delay(20_000)
                            requestOn("开机补开", 0)
                        }
                    }
                    return@launch
                }

                val delayMs = ATTACH_RETRY[minOf(retry, ATTACH_RETRY.lastIndex)]
                retry++
                delay(delayMs)
            }
        }
    }

    private suspend fun observe(source: String, status: Int) {
        val previous = runtime.value.status
        runtime.update { it.copy(status = status, lastSource = source) }
        logger.log("哨兵主开关 -> ${SentryStatus.name(status)}（来源 $source）")
        logger.record(
            "sts",
            "from" to SentryStatus.name(previous),
            "to" to SentryStatus.name(status),
            "src" to source,
        )

        when (status) {
            SentryStatus.OFF -> {
                if (source != "verify") {
                    noteOffAfterSuccess()
                    startEpisode(source)
                }
            }

            SentryStatus.ON -> {
                recordSuccess()
                endEpisode("已开（$source）")
            }
        }
    }

    private suspend fun startEpisode(why: String) {
        if (paused) {
            logger.log("补开已暂停，忽略本轮（$why）")
            return
        }
        if (shouldPauseByFrequency()) {
            pause("frequency")
            return
        }

        generation++
        episodeJob?.cancel()
        episodeStart = now()
        attempts = 0
        val myGeneration = generation

        if (!settings.value.autoRearm) {
            runtime.update { it.copy(nextAttemptAt = null) }
            logger.log("自动补开已关闭，仅记录（$why）")
            logger.record("episode_skip", "why" to why, "reason" to "autoRearm=false")
            return
        }

        // 唯一判定点之一：准备下发之前。命中即结束本轮，不开轮次也不写 episode_start。
        if (!gateAllows(why)) return
        if (myGeneration != generation) return

        logger.log("开始补开轮次 #$myGeneration（$why），计划 ${RearmPolicy.describe()}")
        logger.record(
            "episode_start",
            "gen" to myGeneration,
            "why" to why,
            "plan" to RearmPolicy.describe(),
        )

        episodeJob = scope.launch {
            try {
                for (index in 1..RearmPolicy.maxAttempts) {
                    val target = episodeStart + RearmPolicy.offsetMs(index)
                    runtime.update {
                        it.copy(nextAttemptAt = target, attemptIndex = index)
                    }

                    val waitMs = target - now()
                    if (waitMs > 0) delay(waitMs)

                    if (!isActive || myGeneration != generation) {
                        logger.record("attempt_skip", "idx" to index, "reason" to "轮次已更换")
                        return@launch
                    }
                    if (!settings.value.autoRearm) {
                        logger.log("自动补开已关闭，取消第 $index 次")
                        logger.record(
                            "attempt_skip",
                            "idx" to index,
                            "reason" to "autoRearm=false",
                        )
                        break
                    }
                    if (runtime.value.status != SentryStatus.OFF) {
                        val current = SentryStatus.name(runtime.value.status)
                        logger.log("补开第 $index 次取消，状态已是 $current")
                        logger.record(
                            "attempt_skip",
                            "idx" to index,
                            "reason" to "状态已变 $current",
                        )
                        break
                    }

                    runtime.update { it.copy(nextAttemptAt = null) }
                    attempts = index
                    lastAttemptAt = now()
                    requestOn("补开第 $index 次（$why）", index)
                    // 闸门可能在下发前结束了本轮（连当前 Job 一起取消）：别再排下一枪
                    if (!isActive) return@launch
                }
            } finally {
                if (myGeneration == generation) {
                    runtime.update { it.copy(nextAttemptAt = null) }
                }
            }
        }
    }

    /** 结束当前轮次并清掉倒计时：不碰失败计数，也不碰服务开关记忆。 */
    private fun stopEpisode() {
        generation++
        episodeJob?.cancel()
        episodeJob = null
        runtime.update { it.copy(nextAttemptAt = null) }
    }

    private fun endEpisode(why: String) {
        stopEpisode()
        logger.log("补开轮次结束：$why")
        logger.record("episode_end", "why" to why, "attempts" to attempts)
    }

    /** 手动恢复：清空失败计数、解除暂停；若当前是关，立刻再补一轮。 */
    fun resumeRearm() {
        if (!started || !paused) return
        paused = false
        consecutiveUnstable = 0
        lastRearmSuccessAt = -1L
        recentSuccessAt.clear()
        runtime.update { it.copy(paused = false, pauseReason = null) }
        logger.log("补开已恢复（手动）")
        logger.record("rearm_resume", "why" to "manual")
        if (runtime.value.status == SentryStatus.OFF) {
            scope.launch { startEpisode("手动恢复") }
        }
    }

    private fun recordSuccess() {
        // 注意：这里不能清 consecutiveUnstable —— 拉锯场景是「成功→很快又被关」，
        // 连续计数要跨轮次累计，只有下一次 OFF 来得够晚（或手动恢复）才清零。
        lastRearmSuccessAt = now()
        recentSuccessAt.addLast(lastRearmSuccessAt)
        pruneSuccesses()
    }

    /** 补开成功后很快又被关 → 记一次“补开无效”，连续多次就暂停。 */
    private fun noteOffAfterSuccess() {
        val last = lastRearmSuccessAt
        if (last < 0L) return
        lastRearmSuccessAt = -1L
        val gap = now() - last
        if (gap > UNSTABLE_WINDOW_MS) {
            consecutiveUnstable = 0
            return
        }
        consecutiveUnstable++
        logger.log("补开无效：${gap}ms 后又被关（连续第 $consecutiveUnstable 次）")
        logger.record("rearm_unstable", "gap_ms" to gap, "count" to consecutiveUnstable)
        if (consecutiveUnstable >= MAX_CONSECUTIVE_UNSTABLE) pause("unstable")
    }

    private fun shouldPauseByFrequency(): Boolean {
        pruneSuccesses()
        return recentSuccessAt.size >= MAX_SUCCESS_IN_WINDOW
    }

    private fun pruneSuccesses() {
        val cutoff = now() - SUCCESS_WINDOW_MS
        while (recentSuccessAt.isNotEmpty() && recentSuccessAt.first() < cutoff) {
            recentSuccessAt.removeFirst()
        }
    }

    private fun pause(reason: String) {
        if (paused) return
        paused = true
        generation++
        episodeJob?.cancel()
        episodeJob = null
        runtime.update {
            it.copy(paused = true, pauseReason = reason, nextAttemptAt = null, attemptIndex = 0)
        }
        logger.log("补开已暂停：$reason")
        logger.record(
            "rearm_pause",
            "reason" to reason,
            "unstable" to consecutiveUnstable,
            "successes" to recentSuccessAt.size,
        )
    }

    private suspend fun requestOn(reason: String, index: Int) {
        if (!started) return
        // 唯一判定点之二：手动入口与「轮次开始后电量变化」都靠这里。命中即结束本轮并直接返回。
        if (!gateAllows(reason)) return
        logger.log("→ 请求开启哨兵：$reason")
        logger.record(
            "attempt_send",
            "idx" to index,
            "reason" to reason,
            "gen" to generation,
        )

        val result = try {
            channel.requestOn()
        } catch (t: Throwable) {
            logger.log("setSwitch 失败: $t")
            logger.record("attempt_error", "idx" to index, "err" to t.toString())
            RequestResult.FAILED
        }

        when (result) {
            RequestResult.BINDER -> Unit

            RequestResult.FALLBACK -> {
                logger.log("兜底：startService(SUGGEST_CARD_SET_SWITCH) 已下发")
                logger.record("attempt_fallback", "idx" to index)
            }

            RequestResult.FAILED -> {
                logger.record("attempt_error", "idx" to index, "err" to "request failed")
            }
        }

        try {
            delay(3_000)
        } catch (_: CancellationException) {
            return
        }

        val status = try {
            channel.readStatus()
        } catch (t: Throwable) {
            logger.log("回读失败: $t")
            logger.record("verify_error", "idx" to index, "err" to t.toString())
            return
        }

        val accepted = status == SentryStatus.ON
        logger.log(
            "回读状态 = ${SentryStatus.name(status)}" +
                if (accepted) "  ✔ 整车已接受"
                else "  ✘ 整车拒绝（门没锁/人在车上/ACC 未下电）",
        )
        logger.record(
            "attempt_verify",
            "idx" to index,
            "sts" to SentryStatus.name(status),
            "ok" to accepted,
        )
        observe("verify", status)
    }

    private suspend fun pollLoop() {
        delay(8_000)
        while (currentCoroutineContext().isActive && started) {
            if (channel.isConnected) {
                // 顺带刷新电量：读它不该挡住「状态变了就补开」这条主路径
                val status = try {
                    channel.readStatus()
                } catch (t: Throwable) {
                    logger.log("巡检失败: $t")
                    logger.record("poll_error", "err" to t.toString())
                    null
                }

                if (status != null) {
                    if (status != runtime.value.status) {
                        observe("poll", status)
                    } else if (status == SentryStatus.OFF &&
                        settings.value.autoRearm &&
                        needsNewEpisode()
                    ) {
                        val age = now() - episodeStart
                        if (age > 60_000L || episodeStart < 0L) {
                            logger.log("巡检：仍为关且本轮已收工，续一轮")
                            startEpisode("巡检续轮")
                        }
                    }
                }
                refreshSoc()
            }

            val waitMs = when {
                !channel.isConnected -> 15_000L
                isInteractive() -> 60_000L
                else -> 20_000L
            }
            delay(waitMs)
        }
    }

    /** 取一份当前电量：5 分钟内的读数复用，过期才重读。 */
    private suspend fun socSnapshot(): Float? {
        if (socCheckedAt >= 0 && now() - socCheckedAt < SOC_TTL_MS) {
            return runtime.value.socPercent
        }
        return refreshSoc()
    }

    /** 顺带读一次电量并写运行态：界面只读运行态，不碰通道。 */
    private suspend fun refreshSoc(): Float? {
        val at = now()
        socCheckedAt = at
        val raw = try {
            socSource.readPercent()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (t: Throwable) {
            return markSocUnavailable(t.toString())
        }

        // 只收 0–100 的有限浮点：0 是合法读数，越界与非有限值一律当读不到。
        val percent = raw?.takeIf { it.isFinite() && it in 0f..100f }
        if (percent == null) {
            return markSocUnavailable(if (raw == null) "null" else "越界或非有限: $raw")
        }

        if (runtime.value.socPercent != percent) {
            logger.log("电量 $percent%")
        }
        lastSocOk = true
        runtime.update { it.copy(socPercent = percent, socReadAt = at) }
        // 读数一变就重算闸门状态：界面与手动按钮立刻跟着走，不必等到下一次判定
        evaluateGate(percent, settings.value)
        return percent
    }

    /** 读不到：清空运行态里的读数；同一段「读不到」只记一条事件，不刷屏。 */
    private fun markSocUnavailable(error: String): Float? {
        if (lastSocOk != false) {
            logger.log("电量不可用：$error")
            logger.record("soc_unavailable", "err" to error)
        }
        lastSocOk = false
        runtime.update { it.copy(socPercent = null, socReadAt = null) }
        // 读不到 → 不拦（fail-open）：界面立刻解除「已拦截」
        evaluateGate(null, settings.value)
        return null
    }

    /**
     * 重算闸门状态：只更新内存标志与运行态 [KeeperRuntime.gateBlocked]，**不写事件、不碰轮次**。
     *
     * 三个调用点：① 每次电量刷新之后（[refreshSoc] / [markSocUnavailable]，界面跟着读数走）；
     * ② 闸门设置变化时（[observeSettings]）；③ 判定点 [gateAllows]（那里才写 `gate_skip`、结束本轮）。
     *
     * 闸门关 → 不拦；读不到 → 不拦（fail-open）；已拦 → 仅 `soc ≥ 阈值 + 3` 放行；未拦 → `soc < 阈值` 即拦。
     * 返回 true = 拦着。
     */
    private fun evaluateGate(soc: Float?, current: KeeperSettings): Boolean {
        val threshold = current.gateThreshold
        val blocked = current.gateEnabled && soc != null &&
            if (gateBlocked) {
                soc < threshold + KeeperSettings.GATE_HYSTERESIS_PERCENT
            } else {
                soc < threshold
            }

        if (blocked) {
            gateBlocked = true
            if (!runtime.value.gateBlocked) runtime.update { it.copy(gateBlocked = true) }
            return true
        }

        if (gateBlocked) {
            logger.log(
                if (soc == null) "低电量闸门放行：电量不可用，照常补开"
                else "低电量闸门放行：电量 $soc% ≥ 阈值 $threshold%",
            )
        }
        releaseGate()
        return false
    }

    /**
     * 低电量闸门：准备下发之前的唯一判定点（[startEpisode] 与 [requestOn] 各调用一次）。
     *
     * 返回 true = 放行；false = 已拦截，并已结束本轮（不下发、不回读、不累计失败、不进暂停）。
     * 状态本身由 [evaluateGate] 维持（电量刷新与设置变化都会先重算），所以只有这里写事件：
     * 一段连续拦截只记一条 `gate_skip`，之后每次判定只 `log()`。
     */
    private suspend fun gateAllows(why: String): Boolean {
        val current = settings.value
        // 与界面共用同一份缓存：5 分钟内的读数直接复用，判定本身不额外发读请求。
        val soc = socSnapshot()
        val threshold = current.gateThreshold
        if (!evaluateGate(soc, current)) return true

        val percent = soc ?: return true // 上面已排除（读不到一律不拦），这里只为智能转换
        logger.log("低电量闸门：电量 $percent% < 阈值 $threshold%，本轮不补开（$why）")
        if (!gateSkipRecorded) {
            gateSkipRecorded = true
            logger.record(
                "gate_skip",
                "soc" to percent,
                "threshold" to threshold,
                "reason" to "低电量",
            )
            endEpisode("低电量闸门")
        } else {
            stopEpisode()
        }
        return false
    }

    /** 放行（或闸门被关掉 / 阈值被改）：清掉内存里的滞回与去重状态，界面立刻恢复。 */
    private fun releaseGate() {
        gateBlocked = false
        gateSkipRecorded = false
        if (runtime.value.gateBlocked) {
            runtime.update { it.copy(gateBlocked = false) }
        }
    }

    private fun needsNewEpisode(): Boolean {
        if (attempts == 0) return true
        return now() - lastAttemptAt > 5L * 60_000L
    }

    private suspend fun observeSettings() {
        var previous = settings.value
        settings.drop(1).collect { current ->
            val changed = buildList {
                if (previous.autoRearm != current.autoRearm) add("autoRearm")
                if (previous.rearmOnBoot != current.rearmOnBoot) add("rearmOnBoot")
                if (previous.rearmOnScreenOff != current.rearmOnScreenOff) add("rearmOnScreenOff")
                if (previous.gateEnabled != current.gateEnabled) add("gateEnabled")
                if (previous.gateThreshold != current.gateThreshold) add("gateThreshold")
                if (previous.themeMode != current.themeMode) add("themeMode")
            }
            changed.forEach { key ->
                logger.log("参数变更 $key -> 重新加载")
                logger.record("pref_change", "key" to key)
            }
            // 闸门设置一变就清掉粘滞的拦截状态、按新设置重算一次：拦不拦只看「电量 < 新阈值」，
            // 之后才恢复「阈值 + 3」的滞回。闸门关掉时这一句同样立刻放行。
            if (previous.gateEnabled != current.gateEnabled ||
                previous.gateThreshold != current.gateThreshold
            ) {
                releaseGate()
                evaluateGate(runtime.value.socPercent, current)
            }
            previous = current
        }
    }

    private companion object {
        val ATTACH_RETRY = longArrayOf(5_000L, 15_000L, 30_000L, 60_000L)

        /** 补开后这么多毫秒内又被关，记一次“补开无效”。 */
        const val UNSTABLE_WINDOW_MS = 60_000L
        const val MAX_CONSECUTIVE_UNSTABLE = 3

        /** 电量读数的复用窗口：一次读数在 5 分钟内复用，过期在判定前重读。 */
        const val SOC_TTL_MS = 5L * 60_000L

        /** 滚动窗口内补开成功次数上限，超出就暂停（防车机周期性关哨兵的拉锯）。 */
        const val SUCCESS_WINDOW_MS = 30L * 60_000L
        const val MAX_SUCCESS_IN_WINDOW = 4
    }
}
