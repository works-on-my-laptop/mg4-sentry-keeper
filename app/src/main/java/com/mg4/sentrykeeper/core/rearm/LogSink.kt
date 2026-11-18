package com.mg4.sentrykeeper.core.rearm

interface LogSink {
    fun log(message: String)

    fun record(event: String, vararg extras: Pair<String, Any?>)
}
