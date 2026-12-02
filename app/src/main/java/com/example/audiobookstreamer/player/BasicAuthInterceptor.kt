package com.example.audiobookstreamer.player

import okhttp3.Credentials
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Injects HTTP Basic authentication only for requests targeting the configured WebDAV host.
 */
class BasicAuthInterceptor(
    private val allowedHost: String,
    username: String,
    password: String
) : Interceptor {
    private val authHeaderValue: String = Credentials.basic(username, password, Charsets.UTF_8)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.url.host.equals(allowedHost, ignoreCase = true)) {
            return chain.proceed(request)
        }
        val authenticated = request.newBuilder()
            .header("Authorization", authHeaderValue)
            .build()
        return chain.proceed(authenticated)
    }
}
