package com.mg4.sentrykeeper.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.mg4.sentrykeeper.MainActivity
import com.mg4.sentrykeeper.SentryKeeperApp
import com.mg4.sentrykeeper.core.data.AppContainer
import com.mg4.sentrykeeper.core.dvr.DvrSentryChannel
import com.mg4.sentrykeeper.core.model.KeeperRuntime
import com.mg4.sentrykeeper.core.model.KeeperSettings
import com.mg4.sentrykeeper.core.model.SentryStatus
import com.mg4.sentrykeeper.core.rearm.KeeperController
import com.mg4.sentrykeeper.core.rearm.RearmStatsSink
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class KeeperService : LifecycleService() {

    private lateinit var container: AppContainer
    private lateinit var controller: KeeperController

    private var notificationJob: Job? = null
    private var screenReceiver: BroadcastReceiver? = null

    override fun onCreate() {
        super.onCreate()
        container = (application as SentryKeeperApp).container

        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification("等待连接 CoreServiceManager"))

        notificationJob = lifecycleScope.launch {
            container.runtime
                .map(::notificationText)
                .distinctUntilChanged()
                .collect(::updateNotification)
        }

        val settings = container.settings.settings.stateIn(
            lifecycleScope,
            SharingStarted.Eagerly,
            KeeperSettings(),
        )
        val channel = DvrSentryChannel(this, container.logger)
        controller = KeeperController(
            channel = channel,
            socSource = channel,
            settings = settings,
            runtime = container.runtime,
            logger = container.logger,
            scope = lifecycleScope,
            isInteractive = {
                (getSystemService(POWER_SERVICE) as PowerManager).isInteractive
            },
            // 回读确认成功 → 应用级协程异步落盘；DataStore 写不阻塞补开请求链。
            stats = RearmStatsSink { atMillis ->
                container.applicationScope.launch {
                    container.stats.recordSuccess(atMillis)
                }
            },
        )
        controller.start()
        registerScreenReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_RESUME_REARM) {
            controller.resumeRearm()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (::controller.isInitialized) {
            controller.stop()
        }
        notificationJob?.cancel()
        screenReceiver?.let { receiver ->
            runCatching { unregisterReceiver(receiver) }
        }
        screenReceiver = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun registerScreenReceiver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val action = intent.action ?: return
                container.logger.log("广播: $action")
                container.logger.record("broadcast", "action" to action)
                if (action == Intent.ACTION_SCREEN_OFF) {
                    controller.onScreenOff()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(
            this,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        screenReceiver = receiver
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannelCompat.Builder(
            CHANNEL_ID,
            NotificationManagerCompat.IMPORTANCE_LOW,
        )
            .setName("哨兵看守")
            .setShowBadge(false)
            .build()
        NotificationManagerCompat.from(this).createNotificationChannel(channel)
    }

    private fun buildNotification(text: String) =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("哨兵看守")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openAppIntent())
            .build()

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java)
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    @SuppressLint("MissingPermission")
    private fun updateNotification(text: String) {
        // targetSdk 30：车机是 Android 10，POST_NOTIFICATIONS 运行时权限不适用。
        // 前台服务通知是 Android 的强制要求，失败也不会影响补开逻辑。
        runCatching {
            NotificationManagerCompat.from(this)
                .notify(NOTIFICATION_ID, buildNotification(text))
        }
    }

    private fun notificationText(runtime: KeeperRuntime): String {
        if (!runtime.running || !runtime.linked) {
            return "等待连接 CoreServiceManager"
        }
        return "${SentryStatus.name(runtime.status)} · ${runtime.lastSource ?: "—"}"
    }

    companion object {
        const val ACTION_RESUME_REARM = "resume_rearm"

        private const val CHANNEL_ID = "sentry_keeper"
        private const val NOTIFICATION_ID = 0x5E47

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, KeeperService::class.java),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, KeeperService::class.java))
        }
    }
}
