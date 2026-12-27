package com.zeroagent.app

import java.net.ProtocolException
import okhttp3.Interceptor
import okhttp3.OkHttpClient

// Check queued calls before connection setup and every network attempt (including
// redirects). An already dispatched request cannot be recalled by this guard.
internal fun OkHttpClient.Builder.withRestoreGuard(
    blocked: () -> Boolean = { LocalSettings.operationsBlocked }
): OkHttpClient.Builder {
    val guard = Interceptor { chain ->
        if (blocked()) throw ProtocolException()
        val response = chain.proceed(chain.request())
        if (blocked()) {
            response.close()
            throw ProtocolException()
        }
        response
    }
    return addInterceptor(guard).addNetworkInterceptor(guard)
}
