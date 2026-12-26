package com.mg4.sentrykeeper.core.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mg4.sentrykeeper.core.model.RearmStats
import com.mg4.sentrykeeper.core.model.nextLocalMidnightMillis
import java.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

private val Context.statsDataStore by preferencesDataStore(
    name = "sentry_keeper_stats",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * 两张补开统计卡的持久化：`last_success_at`（毫秒）/ `today_day`（`yyyy-MM-dd`）/ `today_count`。
 *
 * 写入点只有一个：控制器回读确认「整车已接受」后经 [com.mg4.sentrykeeper.core.rearm.RearmStatsSink]
 * 落到这里；attach / 回调 / 巡检读到的 ON 不算成功。关服务、关开关都不清空这三个 key。
 *
 * 日期一律按 [clock] 的时区算（默认车机时区），与界面文案共用 [RearmStats] 的纯函数。
 */
class StatsRepository(
    private val context: Context,
    private val logger: EventLogger,
    private val clock: Clock = Clock.systemDefaultZone(),
) {

    private object Keys {
        val lastSuccessAt = longPreferencesKey("last_success_at")
        val todayDay = stringPreferencesKey("today_day")
        val todayCount = intPreferencesKey("today_count")
    }

    val stats: Flow<RearmStats> = combine(
        storedStats(),
        localMidnightTicks(),
    ) { stored, _ -> stored }

    /**
     * 落盘的统计值；读失败按空值处理（只记日志），不让损坏的文件把两张卡打没。
     */
    private fun storedStats(): Flow<RearmStats> = context.statsDataStore.data
        .catch { throwable ->
            logger.log("读取补开统计失败: $throwable")
            emit(emptyPreferences())
        }
        .map(::toStats)

    /**
     * 本地午夜边界：只在下一个本地零点醒一次，醒来发一个信号就够。
     *
     * `KeeperViewModel` 的「今日补开」文案在 `combine` 里用 `Clock` 算，光靠 DataStore 流
     * 不会在跨天时重算；这个 ticker 让统计流在零点后再发一次，下游顺带重算。它是冷流，
     * 只在有订阅者时跑（界面用 `stateIn(WhileSubscribed)`），没人看时不挂定时器。
     *
     * `onStart` 先发一次：`combine` 要等每个上游都发过值才会出第一个结果，不先发这一次
     * 统计要等到零点才会到界面。
     */
    private fun localMidnightTicks(): Flow<Unit> = flow {
        while (true) {
            val now = clock.millis()
            delay(nextLocalMidnightMillis(now, clock.zone) - now)
            emit(Unit)
        }
    }.onStart { emit(Unit) }

    /**
     * 记一次回读确认的成功：[atMillis] 缺省取当前时钟，控制器走的路径会传自己的时间源。
     *
     * 写失败只记日志、不抛出：调用点在服务的应用级协程里，抛出去没人接住会带崩进程，
     * 而统计只是展示用，不能反过来影响补开。
     */
    suspend fun recordSuccess(atMillis: Long = clock.millis()) {
        try {
            context.statsDataStore.edit { preferences ->
                val next = toStats(preferences).recordSuccess(atMillis, clock.zone)
                val last = next.lastSuccessAt ?: return@edit
                preferences[Keys.lastSuccessAt] = last
                preferences[Keys.todayCount] = next.countOnDay
                next.countDay?.let { preferences[Keys.todayDay] = it }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (t: Throwable) {
            logger.log("写入补开统计失败: $t")
        }
    }

    private fun toStats(preferences: Preferences): RearmStats = RearmStats(
        lastSuccessAt = preferences[Keys.lastSuccessAt],
        countDay = preferences[Keys.todayDay],
        countOnDay = preferences[Keys.todayCount] ?: 0,
    )
}
