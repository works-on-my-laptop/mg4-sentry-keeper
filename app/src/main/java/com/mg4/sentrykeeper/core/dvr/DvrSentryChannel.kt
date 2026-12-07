package com.mg4.sentrykeeper.core.dvr

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import com.mg4.sentrykeeper.core.rearm.ChannelEvent
import com.mg4.sentrykeeper.core.rearm.LogSink
import com.mg4.sentrykeeper.core.rearm.RequestResult
import com.mg4.sentrykeeper.core.rearm.SentryChannel
import com.mg4.sentrykeeper.core.rearm.SocSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class DvrSentryChannel(
    private val context: Context,
    private val logger: LogSink,
) : SentryChannel, SocSource {

    private val io = Dispatchers.IO.limitedParallelism(1)
    private val mutex = Mutex()

    private val _events = MutableSharedFlow<ChannelEvent>(extraBufferCapacity = 32)
    override val events: SharedFlow<ChannelEvent> = _events.asSharedFlow()

    @Volatile
    override var isConnected: Boolean = false
        private set

    @Volatile
    private var core: IBinder? = null

    @Volatile
    private var tps: String? = null

    @Volatile
    private var sentry: IBinder? = null

    /** 整车服务 Binder 池与 BMS 子服务：只在读电量时按需取一次，然后复用。 */
    @Volatile
    private var vehicle: IBinder? = null

    @Volatile
    private var bms: IBinder? = null

    /** 丢掉整车服务 / BMS 子服务的缓存：断线、关闭、读失败后下一轮重取。 */
    private fun clearBmsCache() {
        vehicle = null
        bms = null
    }

    private var callback: StatusCallback? = null
    private var pendingCore: CompletableDeferred<IBinder?>? = null

    private val coreListener = CoreServiceLink.Listener()

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            logger.log("已绑定 CoreServiceManager: ${name.flattenToShortString()}")
            core = service
            pendingCore?.complete(service)
        }

        override fun onServiceDisconnected(name: ComponentName) {
            logger.log("CoreServiceManager 断开: ${name.flattenToShortString()}")
            dropConnection()
        }

        override fun onBindingDied(name: ComponentName) {
            logger.log("CoreServiceManager binding died: ${name.flattenToShortString()}")
            dropConnection()
        }

        override fun onNullBinding(name: ComponentName) {
            logger.log("CoreServiceManager 返回 null binding: ${name.flattenToShortString()}")
            pendingCore?.complete(null)
        }
    }

    private fun dropConnection() {
        core = null
        tps = null
        sentry = null
        clearBmsCache()
        callback = null
        isConnected = false
        pendingCore?.complete(null)
        runCatching { context.unbindService(connection) }
        _events.tryEmit(ChannelEvent.Disconnected)
    }

    override suspend fun connect(): Boolean = mutex.withLock {
        if (isConnected) return true

        return try {
            val coreBinder = ensureCore() ?: return false

            val id = withContext(io) {
                CoreServiceLink.bindCoreService(coreBinder, coreListener)
            }
            if (id <= 0) {
                logger.log(
                    "bindCoreService 被拒 id=$id" +
                        "（检查 zone.permission.coreservice.BINDERSERVICE 是否已声明）",
                )
                return false
            }

            val tpsName = "TPS_$id"
            tps = tpsName
            logger.log("bindCoreService -> $tpsName")

            val dvr = withContext(io) {
                CoreServiceLink.getServiceBinder(
                    coreBinder,
                    tpsName,
                    DvrProtocol.DVR_SERVICE,
                    DvrProtocol.DVR_SUB,
                )
            }
            logger.log(
                "getServiceBinder($tpsName, ${DvrProtocol.DVR_SERVICE}, \"\") -> " +
                    if (dvr == null) "null" else "ok",
            )
            if (dvr == null) return false

            val sentryBinder = withContext(io) {
                DvrBinder.getSubService(dvr, DvrProtocol.SUB_SENTRY)
            }
            if (sentryBinder == null) {
                logger.log("getService(\"sentrymode\") 返回 null —— 导出通道不可用，转 startService 兜底")
                return false
            }

            val statusCallback = StatusCallback { type, status ->
                _events.tryEmit(ChannelEvent.Status(type, status))
            }
            withContext(io) {
                DvrBinder.registerStatusListener(
                    sentryBinder,
                    DvrProtocol.CLIENT_AUTO,
                    statusCallback,
                )
            }
            logger.log("已注册 onSwitchStsChanged 监听")

            sentry = sentryBinder
            callback = statusCallback
            isConnected = true
            true
        } catch (t: Throwable) {
            logger.log("核心通道失败: $t")
            false
        }
    }

    private suspend fun ensureCore(): IBinder? {
        core?.let { return it }

        val deferred = CompletableDeferred<IBinder?>()
        pendingCore = deferred
        val bound = context.bindService(
            CoreServiceLink.intent(),
            connection,
            Context.BIND_AUTO_CREATE,
        )
        logger.log("bindService(CoreServiceManager) -> $bound")
        if (!bound) {
            pendingCore = null
            return null
        }

        val binder = withTimeoutOrNull(10_000) { deferred.await() }
        pendingCore = null
        if (binder == null) {
            logger.log("等待 CoreServiceManager 绑定超时/失败")
            runCatching { context.unbindService(connection) }
        }
        return binder
    }

    override suspend fun requestOn(): RequestResult = withContext(io) {
        val current = sentry
        if (current != null) {
            try {
                DvrBinder.setSwitch(
                    current,
                    DvrProtocol.SW_MAIN,
                    true,
                    DvrProtocol.CLIENT_AUTO,
                )
                return@withContext RequestResult.BINDER
            } catch (t: Throwable) {
                logger.log("setSwitch 失败: $t")
            }
        }

        try {
            context.startService(DvrBinder.suggestOnIntent())
            RequestResult.FALLBACK
        } catch (t: Throwable) {
            logger.log("兜底 startService 失败: $t")
            RequestResult.FAILED
        }
    }

    override suspend fun readStatus(): Int = withContext(io) {
        val current = sentry ?: error("sentry channel not connected")
        DvrBinder.getSwitch(current, DvrProtocol.SW_MAIN)
    }

    override fun close() {
        val currentSentry = sentry
        val currentCallback = callback
        if (currentSentry != null && currentCallback != null) {
            runCatching {
                DvrBinder.unregisterStatusListener(
                    currentSentry,
                    DvrProtocol.CLIENT_AUTO,
                    currentCallback,
                )
            }
        }

        val currentCore = core
        if (currentCore != null) {
            runCatching { CoreServiceLink.unbindCoreService(currentCore, coreListener) }
        }
        runCatching { context.unbindService(connection) }

        pendingCore?.complete(null)
        pendingCore = null
        core = null
        tps = null
        sentry = null
        clearBmsCache()
        callback = null
        isConnected = false
    }

    /**
     * 读一次电量。**读不到时抛异常说明原因**（核心链路 / 整车服务 / BMS 子服务取不到，或 Binder 事务失败），
     * 控制器把 `t.toString()` 写进 `soc_unavailable.err`，维护者才能分清是哪一跳断了；
     * 只有车机明确回了非成功码才返回 null（那种情况没有任何可读的原因串）。
     */
    override suspend fun readPercent(): Float? = withContext(io) {
        val service = ensureBms()
        try {
            VehicleBinder.readSocPercent(service)
        } catch (t: Throwable) {
            // 通道可能随 OTA 或休眠失效：丢掉缓存，下一轮重取 BMS 子服务；原因原样抛出
            logger.log("读电量失败: $t")
            clearBmsCache()
            throw t
        }
    }

    /**
     * 取 BMS 子服务：整车服务 → 整车 Binder 池 → BMS（索引 10）；取到后缓存复用。
     * 取不到就抛带中文信息的异常（Binder 事务异常原样抛），别把原因吞成 null。
     */
    private fun ensureBms(): IBinder {
        bms?.let { return it }
        val coreBinder = core ?: throw IllegalStateException("核心链路未就绪：CoreServiceManager 未绑定")
        val tpsName = tps ?: throw IllegalStateException("核心链路未就绪：核心服务会话未建立")
        val pool = try {
            vehicle ?: CoreServiceLink.getServiceBinder(
                coreBinder,
                tpsName,
                DvrProtocol.VEHICLE_SERVICE,
                DvrProtocol.VEHICLE_SUB_NAME,
            )?.also { vehicle = it } ?: throw IllegalStateException("整车服务不可用")
        } catch (t: Throwable) {
            logger.log("取整车服务失败: $t")
            clearBmsCache()
            throw t
        }
        return try {
            VehicleBinder.querySubService(pool, DvrProtocol.POOL_BMS)?.also { bms = it }
                ?: throw IllegalStateException("BMS 子服务不可用")
        } catch (t: Throwable) {
            logger.log("取 BMS 子服务失败: $t")
            clearBmsCache()
            throw t
        }
    }
}
