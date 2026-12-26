package com.mg4.sentrykeeper.core.data

import android.content.Context
import com.mg4.sentrykeeper.core.model.KeeperRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow

class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val logger = EventLogger(appContext)
    val settings = SettingsRepository(appContext, logger)
    val stats = StatsRepository(appContext, logger)
    val runtime = MutableStateFlow(KeeperRuntime())

    init {
        logger.start(applicationScope)
    }
}
