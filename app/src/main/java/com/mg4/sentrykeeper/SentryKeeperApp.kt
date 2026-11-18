package com.mg4.sentrykeeper

import android.app.Application
import com.mg4.sentrykeeper.core.data.AppContainer

class SentryKeeperApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
