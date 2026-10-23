package com.bankforwarder.app.net

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * POSTs a [WebhookPayload] as JSON to the configured webhook URL,
 * retrying per [RetryPolicy] (max 3 attempts, 1s / 2s backoff).
 */
class WebhookClient(
    private val client: OkHttpClient = defaultClient(),
) {

    data class Result(
        /** Final HTTP status, or null when no response was ever received. */
        val httpStatus: Int?,
        val attempts: Int,
        val success: Boolean,
        /** Last error message when [success] is false, for logging. */
        val error: String? = null,
    )

    /**
     * @param secret when non-blank, the body is HMAC-SHA256 signed and sent
     * in the `X-Bank-Forwarder-Signature` header (see [HmacSigner]).
     */
    suspend fun postWithRetry(url: String, payload: WebhookPayload, secret: String = ""): Result =
        withContext(Dispatchers.IO) {
            val json = payload.toJson()
            var attempt = 0
            var lastStatus: Int? = null
            var lastError: String? = null

            while (attempt < RetryPolicy.MAX_ATTEMPTS) {
                attempt++
                if (attempt > 1) delay(RetryPolicy.backoffMs(attempt))
                try {
                    val builder = Request.Builder()
                        .url(url)
                        .post(json.toRequestBody(JSON_MEDIA_TYPE))
                        .header("Content-Type", "application/json")
                        .header("User-Agent", "BankWebhookForwarder/1.1")
                        .header("X-Bank-Forwarder-Event", "bank.notification")
                    if (secret.isNotBlank()) {
                        builder.header(
                            "X-Bank-Forwarder-Signature",
                            HmacSigner.headerValue(secret, json),
                        )
                    }
                    val request = builder.build()
                    client.newCall(request).execute().use { response ->
                        lastStatus = response.code
                        lastError = if (response.isSuccessful) null else "HTTP ${response.code}"
                    }
                } catch (e: IOException) {
                    lastStatus = null
                    lastError = e.message ?: e.javaClass.simpleName
                } catch (e: IllegalArgumentException) {
                    // Malformed URL etc. — retrying cannot help.
                    return@withContext Result(null, attempt, success = false, error = e.message)
                }

                if (lastStatus != null && lastStatus in 200..299) {
                    return@withContext Result(lastStatus, attempt, success = true)
                }
                if (!RetryPolicy.shouldRetry(lastStatus, attempt)) break
            }
            Result(lastStatus, attempt, success = false, error = lastError)
        }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
