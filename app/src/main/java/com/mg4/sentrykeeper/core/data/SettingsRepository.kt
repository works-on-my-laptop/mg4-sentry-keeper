package com.mg4.sentrykeeper.core.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mg4.sentrykeeper.core.model.KeeperSettings
import com.mg4.sentrykeeper.core.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(
    name = "sentry_keeper_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

class SettingsRepository(
    private val context: Context,
    private val logger: EventLogger,
) {

    private object Keys {
        val autoRearm = booleanPreferencesKey("auto_rearm")
        val rearmOnBoot = booleanPreferencesKey("rearm_on_boot")
        val rearmOnScreenOff = booleanPreferencesKey("rearm_on_screen_off")
        val themeMode = stringPreferencesKey("theme_mode")
        val keeperEnabled = booleanPreferencesKey("keeper_enabled")
    }

    val settings: Flow<KeeperSettings> = context.settingsDataStore.data
        .catch { throwable ->
            logger.log("读取设置失败: $throwable")
            emit(emptyPreferences())
        }
        .map(::toSettings)

    suspend fun setKeeperEnabled(value: Boolean) {
        context.settingsDataStore.edit { it[Keys.keeperEnabled] = value }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.settingsDataStore.edit { it[Keys.themeMode] = mode.name }
    }

    suspend fun setAutoRearm(value: Boolean) {
        context.settingsDataStore.edit { it[Keys.autoRearm] = value }
    }

    suspend fun setRearmOnBoot(value: Boolean) {
        context.settingsDataStore.edit { it[Keys.rearmOnBoot] = value }
    }

    suspend fun setRearmOnScreenOff(value: Boolean) {
        context.settingsDataStore.edit { it[Keys.rearmOnScreenOff] = value }
    }

    private fun toSettings(preferences: Preferences): KeeperSettings = KeeperSettings(
        autoRearm = preferences[Keys.autoRearm] ?: true,
        rearmOnBoot = preferences[Keys.rearmOnBoot] ?: true,
        rearmOnScreenOff = preferences[Keys.rearmOnScreenOff] ?: true,
        themeMode = ThemeMode.fromKey(preferences[Keys.themeMode]),
        keeperEnabled = preferences[Keys.keeperEnabled],
    )
}
