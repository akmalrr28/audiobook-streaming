package com.example.audiobookstreamer.player

import com.example.audiobookstreamer.data.model.WebDavSettings
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Injects HTTP Basic authentication only for requests targeting the configured WebDAV host.
 * Supports reading the latest settings dynamically when credentials change.
 */
class BasicAuthInterceptor(
    private val settingsProvider: () -> WebDavSettings
) : Interceptor {

    constructor(
        allowedHost: String,
        username: String,
        password: String
    ) : this(
        settingsProvider = {
            WebDavSettings(
                baseUrl = "https://$allowedHost/",
                username = username,
                password = password
            )
        }
    )

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val settings = settingsProvider()
        val allowedHost = settings.baseUrl.trim().toHttpUrlOrNull()?.host.orEmpty()
        if (allowedHost.isEmpty() ||
            settings.username.isBlank() ||
            !request.url.host.equals(allowedHost, ignoreCase = true)
        ) {
            return chain.proceed(request)
        }
        val authHeader = Credentials.basic(settings.username, settings.password, Charsets.UTF_8)
        val authenticated = request.newBuilder()
            .header("Authorization", authHeader)
            .build()
        return chain.proceed(authenticated)
    }
}
