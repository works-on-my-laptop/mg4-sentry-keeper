package com.mg4.sentrykeeper.core.rearm

import kotlinx.coroutines.flow.SharedFlow

sealed interface ChannelEvent {
    data object Disconnected : ChannelEvent

    data class Status(val type: Int, val status: Int) : ChannelEvent
}

enum class RequestResult {
    BINDER,
    FALLBACK,
    FAILED,
}

interface SentryChannel {
    val isConnected: Boolean
    val events: SharedFlow<ChannelEvent>

    suspend fun connect(): Boolean
    suspend fun requestOn(): RequestResult
    suspend fun readStatus(): Int
    fun close()
}
