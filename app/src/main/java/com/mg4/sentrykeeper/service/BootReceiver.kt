package com.mg4.sentrykeeper.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.mg4.sentrykeeper.SentryKeeperApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as SentryKeeperApp
        val action = intent?.action
        app.container.logger.log("BootReceiver: $action")

        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            // 按用户上次显式开关状态决定要不要自启：true 才启动；false / null(未知) 都不启动。
            val pending = goAsync()
            app.container.applicationScope.launch {
                try {
                    val enabled = app.container.settings.settings.first().keeperEnabled
                    if (enabled == true) {
                        KeeperService.start(context)
                        app.container.logger.record("boot_start", "why" to "keeperEnabled=true")
                    } else {
                        app.container.logger.record(
                            "boot_skip",
                            "reason" to if (enabled == false) "disabled" else "unknown",
                        )
                    }
                } finally {
                    pending.finish()
                }
            }
        }
    }
}
