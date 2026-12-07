package com.mg4.sentrykeeper.ui

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mg4.sentrykeeper.SentryKeeperApp
import com.mg4.sentrykeeper.core.data.LogEntry
import com.mg4.sentrykeeper.core.dvr.DvrBinder
import com.mg4.sentrykeeper.core.model.KeeperSettings
import com.mg4.sentrykeeper.core.model.SentryStatus
import com.mg4.sentrykeeper.core.model.ThemeMode
import com.mg4.sentrykeeper.service.KeeperService
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class KeeperUiState(
    val running: Boolean = false,
    val linked: Boolean = false,
    val status: Int = SentryStatus.UNKNOWN,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val entries: List<LogEntry> = emptyList(),
    val nextAttemptAt: Long? = null,
    val attemptIndex: Int = 0,
    val paused: Boolean = false,
    val pauseReason: String? = null,
    /** 最近一次读到的动力电池电量（0–100）；null = 读不到。 */
    val socPercent: Float? = null,
    /** 低电量闸门开关（设置项）。 */
    val gateEnabled: Boolean = true,
    /** 低电量闸门阈值（15–50 的整数百分比）。 */
    val gateThreshold: Int = KeeperSettings.GATE_THRESHOLD_DEFAULT,
    /** 闸门当前是否拦着补开（运行态，界面只读）。 */
    val gateBlocked: Boolean = false,
) {
    /** 界面上的「已拦截」：闸门开着、真的被拦、而且有电量读数（读不到时 fail-open）。 */
    val gateBlocking: Boolean
        get() = gateEnabled && gateBlocked && socPercent != null

    val sentryKnown: Boolean
        get() = running && status != SentryStatus.UNKNOWN

    val sentryOn: Boolean
        get() = sentryKnown && status == SentryStatus.ON

    val sentryOff: Boolean
        get() = sentryKnown && status == SentryStatus.OFF
}

class KeeperViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as SentryKeeperApp).container

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events = _events.asSharedFlow()

    val state: StateFlow<KeeperUiState> = combine(
        container.settings.settings,
        container.logger.entries,
        container.runtime,
    ) { settings, entries, runtime ->
        KeeperUiState(
            running = runtime.running,
            linked = runtime.linked,
            status = runtime.status,
            themeMode = settings.themeMode,
            entries = entries,
            nextAttemptAt = runtime.nextAttemptAt,
            attemptIndex = runtime.attemptIndex,
            paused = runtime.paused,
            pauseReason = runtime.pauseReason,
            socPercent = runtime.socPercent,
            gateEnabled = settings.gateEnabled,
            gateThreshold = settings.gateThreshold,
            gateBlocked = runtime.gateBlocked,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = KeeperUiState(),
    )

    fun setThemeMode(mode: ThemeMode) {
        if (state.value.themeMode == mode) return
        viewModelScope.launch {
            container.settings.setThemeMode(mode)
        }
    }

    /** 低电量闸门开关：写设置仓，控制器监听后立即生效。 */
    fun onGateToggle(enabled: Boolean) {
        if (state.value.gateEnabled == enabled) return
        viewModelScope.launch {
            container.settings.setGateEnabled(enabled)
        }
    }

    /** 低电量闸门阈值：滑杆的离散档位已经是 5 的倍数。 */
    fun onThresholdChange(threshold: Int) {
        if (state.value.gateThreshold == threshold) return
        viewModelScope.launch {
            container.settings.setGateThreshold(threshold)
        }
    }

    /**
     * 「手动开启一次」。这里是**界面守卫**（被拦时连 Intent 都不发、也不弹「已下发一次」）：
     * 真正的拦截判定在 `KeeperController.gateAllows`，界面状态可能比它晚一拍，所以两处都要拦。
     */
    fun openOnce() {
        if (state.value.gateBlocking) {
            // 闸门开着、有读数且被拦：什么都没发，别谎报已下发
            _events.tryEmit("低电量已拦截，未下发")
            return
        }
        val app = getApplication<Application>()
        try {
            if (container.runtime.value.running) {
                ContextCompat.startForegroundService(
                    app,
                    Intent(app, KeeperService::class.java)
                        .setAction(KeeperService.ACTION_REARM_NOW),
                )
                _events.tryEmit("已下发一次")
            } else {
                // 边界：服务没跑就没有电量读数、也没有控制器，这条「手动开启一次」走建议卡片通道，
                // 按 fail-open 放行——低电量闸门只管服务运行期间的补发入口（见 docs/ARCHITECTURE.md §17 第 9 条）。
                app.startService(DvrBinder.suggestOnIntent())
                _events.tryEmit("已通过建议卡片通道下发一次")
            }
        } catch (t: Throwable) {
            _events.tryEmit("下发失败: $t")
        }
    }

    fun toggleKeeper() {
        val app = getApplication<Application>()
        val wasRunning = container.runtime.value.running
        try {
            if (wasRunning) {
                KeeperService.stop(app)
                _events.tryEmit("守卫已停止")
            } else {
                KeeperService.start(app)
                _events.tryEmit("守卫已启动")
            }
            // 只记用户显式操作；开机自启、进程重启都不写，保持三态语义（读不到 = 未知 = 不开机自启）。
            viewModelScope.launch {
                container.settings.setKeeperEnabled(!wasRunning)
            }
        } catch (t: Throwable) {
            _events.tryEmit("操作失败: $t")
        }
    }

    /** 失败保护暂停后，用户手动恢复：清空计数、重新开一轮。 */
    fun resumeRearm() {
        val app = getApplication<Application>()
        if (!container.runtime.value.running) return
        try {
            ContextCompat.startForegroundService(
                app,
                Intent(app, KeeperService::class.java)
                    .setAction(KeeperService.ACTION_RESUME_REARM),
            )
            _events.tryEmit("已恢复补开")
        } catch (t: Throwable) {
            _events.tryEmit("恢复失败: $t")
        }
    }
}
