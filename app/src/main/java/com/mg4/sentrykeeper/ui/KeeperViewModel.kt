package com.mg4.sentrykeeper.ui

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mg4.sentrykeeper.SentryKeeperApp
import com.mg4.sentrykeeper.core.data.LogEntry
import com.mg4.sentrykeeper.core.model.KeeperSettings
import com.mg4.sentrykeeper.core.model.RearmStats
import com.mg4.sentrykeeper.core.model.SentryStatus
import com.mg4.sentrykeeper.service.KeeperService
import java.time.Clock
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class KeeperUiState(
    /** 唯一的「自动补开」开关：`settings.enabled == true`，null（从未设置）当 false。 */
    val enabled: Boolean = false,
    val running: Boolean = false,
    val linked: Boolean = false,
    val status: Int = SentryStatus.UNKNOWN,
    val page: AppPage = AppPage.WATCHING,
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
    /** 最近一次回读确认成功的时刻（毫秒）；null = 还没有成功记录。原始值，卡片文案在下方。 */
    val lastSuccessAt: Long? = null,
    /** 车机本地日期内的成功次数；跨天自动归零。原始值，卡片文案在下方。 */
    val successCountToday: Int = 0,
    /** 「上次补开」数值：今天 `HH:mm`，跨天 `MM-DD HH:mm`，无记录 `—`。 */
    val lastRearmLabel: String = RearmStats.NO_LAST_SUCCESS,
    /** 「上次补开」副文：有记录 `整车已接受`，无记录 `暂无记录`。 */
    val lastRearmSubtitle: String = RearmStats.NO_LAST_SUBTITLE,
    /** 「今日补开」数值：`N 次`（0 也写 `0 次`）。 */
    val todayCountLabel: String = RearmStats.TODAY_EMPTY_LABEL,
    /** 「今日补开」副文：0 → `今日暂无成功`，有成功 → `全部成功`。 */
    val todayCountSubtitle: String = RearmStats.TODAY_EMPTY_SUBTITLE,
)

/**
 * [clock] 只用来把毫秒时间戳格式化成「今天 / 跨天」的本地文案；默认车机时区。
 *
 * `@JvmOverloads` 保留 `KeeperViewModel(Application)` 这个构造器：`viewModel()` 的默认工厂
 * 反射找的正是它，多一个带默认值的参数会让默认工厂找不到构造器。
 */
class KeeperViewModel @JvmOverloads constructor(
    application: Application,
    private val clock: Clock = Clock.systemDefaultZone(),
) : AndroidViewModel(application) {

    private val container = (application as SentryKeeperApp).container

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events = _events.asSharedFlow()

    /** 当前顶层页面；纯 Kotlin 状态流，不依赖导航库。 */
    private val _page = MutableStateFlow(AppPage.WATCHING)

    val state: StateFlow<KeeperUiState> = combine(
        container.settings.settings,
        container.logger.entries,
        container.runtime,
        _page,
        container.stats.stats,
    ) { settings, entries, runtime, page, stats ->
        val nowMillis = clock.millis()
        val zone = clock.zone
        KeeperUiState(
            enabled = settings.enabled == true,
            running = runtime.running,
            linked = runtime.linked,
            status = runtime.status,
            page = page,
            entries = entries,
            nextAttemptAt = runtime.nextAttemptAt,
            attemptIndex = runtime.attemptIndex,
            paused = runtime.paused,
            pauseReason = runtime.pauseReason,
            socPercent = runtime.socPercent,
            gateEnabled = settings.gateEnabled,
            gateThreshold = settings.gateThreshold,
            gateBlocked = runtime.gateBlocked,
            lastSuccessAt = stats.lastSuccessAt,
            successCountToday = stats.successCountToday(nowMillis, zone),
            lastRearmLabel = stats.lastSuccessLabel(nowMillis, zone),
            lastRearmSubtitle = stats.lastSuccessSubtitle(),
            todayCountLabel = stats.todayCountLabel(nowMillis, zone),
            todayCountSubtitle = stats.todayCountSubtitle(nowMillis, zone),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = KeeperUiState(),
    )

    fun onNavigate(page: AppPage) {
        _page.value = page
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
     * 唯一的开关：打开 = 写 `enabled=true` 再启动看守服务；关闭 = 写 `enabled=false` 再停服务。
     *
     * **先落盘、再动作**：`enabled` 是「用户上次的选择」，写失败就什么都不做；反过来先停服务
     * 再写盘，一旦进程在中间被杀，会留下「开关是关、记忆还是开」——下次开机会自启，与
     * 「关闭即停、不自启」相反。服务启停失败只提示，不改记忆（用户的选择已经记下了）。
     *
     * 只记用户显式操作——开机自启、进程被拉起都不写，所以读不到（null）就是从未设置过。
     */
    fun onToggleEnabled() {
        val app = getApplication<Application>()
        val enable = !state.value.enabled
        viewModelScope.launch {
            try {
                container.settings.setEnabled(enable)
            } catch (t: Throwable) {
                _events.tryEmit("操作失败: $t")
                return@launch
            }
            try {
                if (enable) {
                    KeeperService.start(app)
                    _events.tryEmit("守卫已启动")
                } else {
                    KeeperService.stop(app)
                    _events.tryEmit("守卫已停止")
                }
            } catch (t: Throwable) {
                _events.tryEmit("操作失败: $t")
            }
        }
    }

    /** 失败保护暂停后，用户点「恢复自动补开」：清空计数、重新开一轮。 */
    fun onResumeRearm() {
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
