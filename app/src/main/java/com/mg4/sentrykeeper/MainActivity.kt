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
import com.mg4.sentrykeeper.core.model.ThemeMode
import com.mg4.sentrykeeper.ui.KeeperScreen
import com.mg4.sentrykeeper.ui.KeeperViewModel
import com.mg4.sentrykeeper.ui.SentryKeeperTheme
import com.mg4.sentrykeeper.ui.applySystemBars
import com.mg4.sentrykeeper.ui.resolveDark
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
            resolveSurfaceArgb(ThemeMode.SYSTEM, systemDark),
            systemDark,
        )

        lifecycleScope.launch {
            val initial = withTimeoutOrNull(1_500) {
                container.settings.settings.first()
            } ?: KeeperSettings()

            val dark = resolveDark(initial.themeMode, systemDark)
            applySystemBars(
                window,
                resolveSurfaceArgb(initial.themeMode, systemDark),
                dark,
            )

            setContent {
                val viewModel: KeeperViewModel = viewModel()
                val state by viewModel.state.collectAsStateWithLifecycle()
                val context = LocalContext.current

                LaunchedEffect(viewModel) {
                    viewModel.events.collect { message ->
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    }
                }

                SentryKeeperTheme(state.themeMode) {
                    KeeperScreen(
                        state = state,
                        onOpenOnce = viewModel::openOnce,
                        onToggleKeeper = viewModel::toggleKeeper,
                        onResumeRearm = viewModel::resumeRearm,
                        onThemeChange = viewModel::setThemeMode,
                        onGateToggle = viewModel::onGateToggle,
                        onThresholdChange = viewModel::onThresholdChange,
                    )
                }
            }
        }
    }
}
