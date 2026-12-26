package com.mg4.sentrykeeper

import android.content.res.Configuration
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mg4.sentrykeeper.core.model.KeeperSettings
import com.mg4.sentrykeeper.service.KeeperService
import com.mg4.sentrykeeper.ui.KeeperScreen
import com.mg4.sentrykeeper.ui.KeeperViewModel
import com.mg4.sentrykeeper.ui.SentryKeeperTheme
import com.mg4.sentrykeeper.ui.applySystemBars
import com.mg4.sentrykeeper.ui.resolveSurfaceArgb
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val container = (application as SentryKeeperApp).container
        val systemDark = (resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

        applySystemBars(
            window,
            resolveSurfaceArgb(systemDark),
            systemDark,
        )

        lifecycleScope.launch {
            val initial = withTimeoutOrNull(1_500) {
                container.settings.settings.first()
            } ?: KeeperSettings()

            // 开关记忆是「开」但服务没在跑（用户 force-stop 后再打开 App、或进程被系统回收）：
            // 界面会一直停在「正在连接」，这里把服务补起来。已运行时不重复决策，重复调用也幂等；
            // 开机自启仍只由 BootReceiver 负责。
            if (initial.enabled == true && !container.runtime.value.running) {
                runCatching { KeeperService.start(this@MainActivity) }
                    .onFailure { container.logger.log("补启动看守服务失败: $it") }
            }

            setContent {
                val viewModel: KeeperViewModel = viewModel()
                val state by viewModel.state.collectAsStateWithLifecycle()
                val context = LocalContext.current

                LaunchedEffect(viewModel) {
                    viewModel.events.collect { message ->
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    }
                }

                SentryKeeperTheme {
                    KeeperScreen(
                        state = state,
                        onToggleEnabled = viewModel::onToggleEnabled,
                        onResumeRearm = viewModel::onResumeRearm,
                        onGateToggle = viewModel::onGateToggle,
                        onThresholdChange = viewModel::onThresholdChange,
                        onNavigate = viewModel::onNavigate,
                    )
                }
            }
        }
    }
}
