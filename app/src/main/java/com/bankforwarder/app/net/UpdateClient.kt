package com.bankforwarder.app.net

import com.bankforwarder.app.core.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Fetches the latest-release feed (see [UpdateChecker.FEED_URL]) and
 * parses it. Any failure (offline, 404, bad body) returns null — an
 * update check must never crash or block the app.
 */
class UpdateClient {

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun fetchLatest(): UpdateChecker.UpdateInfo? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(UpdateChecker.FEED_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "BankWebhookForwarder-Android")
            .get()
            .build()
        try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body?.string() ?: return@withContext null
                UpdateChecker.parseLatestRelease(body)
            }
        } catch (e: Exception) {
            null
        }
    }
}
