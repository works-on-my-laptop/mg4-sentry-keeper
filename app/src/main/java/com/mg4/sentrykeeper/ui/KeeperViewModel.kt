package com.mg4.sentrykeeper.ui

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mg4.sentrykeeper.SentryKeeperApp
import com.mg4.sentrykeeper.core.data.LogEntry
import com.mg4.sentrykeeper.core.dvr.DvrBinder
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
) {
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

    fun openOnce() {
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
