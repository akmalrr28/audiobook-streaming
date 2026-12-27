package com.example.audiobookstreamer.player

import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.data.model.WebDavSettings
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Injects HTTP Basic authentication only for requests targeting the configured WebDAV host.
 *
 * Supports multi-account setups (including multiple Koofr accounts sharing the exact same
 * `app.koofr.net` host) by honoring an optional internal [HEADER_ACCOUNT_ID] header or
 * [defaultAccountIdProvider], stripping the internal header before the request leaves the device.
 */
class BasicAuthInterceptor(
    private val settingsProvider: () -> WebDavSettings,
    private val defaultAccountIdProvider: () -> String = { WebDavAccount.PRIMARY_ID }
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
        val original = chain.request()
        val explicitAccountId = original.header(HEADER_ACCOUNT_ID)?.trim()?.takeIf { it.isNotEmpty() }
        val targetAccountId = explicitAccountId ?: defaultAccountIdProvider()
        val settings = settingsProvider()
        val account = settings.findAccount(targetAccountId) ?: settings.primaryAccount

        // Always strip the internal routing header before hitting the network.
        val sanitizedBuilder = original.newBuilder().removeHeader(HEADER_ACCOUNT_ID)

        if (account == null) {
            return chain.proceed(sanitizedBuilder.build())
        }
        val allowedHost = account.baseUrl.trim().toHttpUrlOrNull()?.host.orEmpty()
        if (allowedHost.isEmpty() ||
            account.username.isBlank() ||
            !original.url.host.equals(allowedHost, ignoreCase = true)
        ) {
            return chain.proceed(sanitizedBuilder.build())
        }
        val authHeader = Credentials.basic(account.username, account.password, Charsets.UTF_8)
        val authenticated = sanitizedBuilder
            .header("Authorization", authHeader)
            .build()
        return chain.proceed(authenticated)
    }

    companion object {
        const val HEADER_ACCOUNT_ID = "X-Audiobook-Account-Id"
    }
}
