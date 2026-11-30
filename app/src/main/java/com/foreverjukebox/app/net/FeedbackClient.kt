package com.foreverjukebox.app.net

import android.os.Build
import com.foreverjukebox.app.BuildConfig
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Submits in-app feedback and bug reports to a Google Form via its public `formResponse`
 * endpoint (form-urlencoded POST, no auth). A submission carries only the user's feedback
 * text, the app version, a basic device summary, and, in Server mode, the configured
 * server's origin or the listen link of the current track on it. PRIVACY.md covers the
 * Play build, which has no Server mode, so it lists only the first three; keep it in sync
 * with what a Play build sends. The form belongs to the server instance, which names it in
 * its app config ([parseFeedbackForm]); the web app posts to the same form.
 *
 * Google answers a successful submission with the confirmation page (following a redirect,
 * which OkHttp does by default) but also answers rejected submissions with HTTP 200 by
 * redirecting back to the form's `viewform` page, so success requires both
 * [okhttp3.Response.isSuccessful] and a final URL that isn't the form itself.
 * Version/device strings are passed in rather than read here so the network path stays
 * unit-testable on the JVM.
 */
class FeedbackClient(private val client: OkHttpClient = defaultClient) {
    /**
     * Returns true when Google accepted the submission; false on any HTTP or network
     * failure. Makes a single attempt; a failed submission is not retried or retained.
     */
    suspend fun submit(
        form: FeedbackForm,
        feedback: String,
        appVersion: String,
        deviceInfo: String,
        host: String? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val body = FormBody.Builder()
            .add(form.feedbackEntry, feedback)
            .add(form.appVersionEntry, appVersion)
            .add(form.deviceEntry, deviceInfo)
            .apply { if (!host.isNullOrBlank()) add(form.hostEntry, host) }
            .build()
        val request = Request.Builder().url(form.endpoint).post(body).build()
        try {
            client.newCall(request).execute().use {
                it.isSuccessful && !it.request.url.encodedPath.endsWith("viewform")
            }
        } catch (_: IOException) {
            false
        }
    }

    companion object {
        /**
         * The origin (scheme, host, non-default port) of [baseUrl], e.g.
         * "https://jukebox.example.com:8443"; null when it isn't an http(s) URL. Path, query,
         * and credentials are dropped so only the server's identity is reported.
         */
        internal fun hostSummary(baseUrl: String): String? {
            val url = baseUrl.trim().toHttpUrlOrNull() ?: return null
            return url.newBuilder()
                .username("")
                .password("")
                .encodedPath("/")
                .query(null)
                .fragment(null)
                .build()
                .toString()
                .trimEnd('/')
        }

        /** e.g. "Android 2026.08.1-dev (Build 42)"; the form is shared, so the platform leads. */
        fun appVersionSummary(): String =
            "Android ${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})"

        /** Reads [android.os.Build], so it only works on Android — tests pass literals instead. */
        fun deviceSummary(): String =
            "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} " +
                "(SDK ${Build.VERSION.SDK_INT})"

        private val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            // Bounds the whole request (including cross-route retries) so a black-holed
            // network can't stall a submission indefinitely.
            .callTimeout(30, TimeUnit.SECONDS)
            .addNetworkInterceptor(CleartextGuardInterceptor)
            .build()
    }
}

data class FeedbackForm(
    val endpoint: String,
    val feedbackEntry: String,
    val appVersionEntry: String,
    val deviceEntry: String,
    val hostEntry: String
)

private val FORM_ID_PATTERN = Regex("[A-Za-z0-9_-]+")
private val ENTRY_ID_PATTERN = Regex("[0-9]+")

/**
 * Parses the app-config `feedback_form` value,
 * "<form id>,<feedback entry>,<app version entry>,<device entry>,<host entry>" with numeric
 * entry ids; null when it is absent or malformed. Same rules as the web `parseFeedbackForm`.
 */
fun parseFeedbackForm(value: String?): FeedbackForm? {
    val parts = value.orEmpty().split(",").map { it.trim() }
    val entries = parts.drop(1)
    if (parts.size != 5 || !FORM_ID_PATTERN.matches(parts[0]) || !entries.all(ENTRY_ID_PATTERN::matches)) {
        return null
    }
    val (feedback, appVersion, device, host) = entries.map { "entry.$it" }
    return FeedbackForm(
        endpoint = "https://docs.google.com/forms/d/e/${parts[0]}/formResponse",
        feedbackEntry = feedback,
        appVersionEntry = appVersion,
        deviceEntry = device,
        hostEntry = host
    )
}
