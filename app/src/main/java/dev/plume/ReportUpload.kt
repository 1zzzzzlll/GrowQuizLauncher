package dev.plume

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Ships a daily compatibility report to our server: who this TV is ([DeviceProbe]), what went
 * wrong since the last report ([DiagLog] lines) and the last crash ([CrashLog]). This is how
 * firmware we have never seen tells us what to adapt — the report lands in
 * /root/growquiz-reports/&lt;device&gt;/ on the update server, and the scheduled adaptation pass
 * reads it from there.
 *
 * Privacy by design: the device is identified by a random id created on first run, not by any
 * hardware id; no viewing data, answers or stats leave the TV.
 *
 * Throttled to one attempt per [INTERVAL_MS]; a failed send keeps the events, so the next day's
 * report carries them (the on-disk log is trimmed to the newest 1500 lines either way).
 */
object ReportUpload {
    /** Sibling of the update directory on the same host; the receiver service lives behind it. From secrets.properties. */
    private val URL = BuildConfig.REPORT_URL

    /** Shared secret against casual abuse, read by the receiver. From secrets.properties, not the repo. */
    private val TOKEN = BuildConfig.REPORT_TOKEN

    private const val PREFS = "report_upload"
    private const val KEY_LAST = "last_upload_at"
    private const val KEY_LAST_OK = "last_upload_ok"
    private const val KEY_LAST_LINE = "last_upload_line"
    private const val KEY_ID = "device_id"
    internal const val INTERVAL_MS = 12L * 60 * 60 * 1000
    internal const val FAIL_RETRY_MS = 30L * 60 * 1000
    internal const val CRASH_RETRY_MS = 5L * 60 * 1000
    private const val DNS_RETRY_WAIT_MS = 5_000L
    private const val MAX_BODY = 512 * 1024

    @Volatile private var sending = false

    /**
     * Pure-JVM throttle decision:
     * - An un-uploaded crash bypasses the 12-hour interval (guarded by a 5-minute retry floor);
     * - A failed routine upload retries after 30 minutes instead of waiting 12 hours;
     * - Healthy routine uploads stay on the 12-hour cadence.
     */
    internal fun shouldAttemptUpload(
        now: Long,
        lastAttemptAt: Long,
        lastOk: Boolean,
        hasUnuploadedCrash: Boolean,
    ): Boolean {
        if (lastAttemptAt <= 0L) return true
        val elapsed = now - lastAttemptAt
        if (elapsed < 0L) return true // clock jumped backward
        val wait = when {
            hasUnuploadedCrash -> CRASH_RETRY_MS
            !lastOk -> FAIL_RETRY_MS
            else -> INTERVAL_MS
        }
        return elapsed >= wait
    }

    /** One attempt, if the last one is long enough ago and the network is up. Safe to call often. */
    fun maybeUpload(context: Context) {
        if (URL.isBlank() || TOKEN.isBlank()) return // built without secrets.properties: no receiver to talk to
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val lastAt = prefs.getLong(KEY_LAST, 0L)
        val lastOk = prefs.getBoolean(KEY_LAST_OK, true)
        val hasCrash = CrashLog.hasUnuploaded(app)
        if (!shouldAttemptUpload(now, lastAt, lastOk, hasCrash)) return
        if (!online(app) || sending) return
        sending = true
        prefs.edit().putLong(KEY_LAST, now).apply()
        Thread {
            try {
                val ok = send(app, prefs)
                prefs.edit().putBoolean(KEY_LAST_OK, ok).apply()
            } catch (e: Exception) {
                prefs.edit().putBoolean(KEY_LAST_OK, false).apply()
                DiagLog.event("report_upload_fail", e.message ?: e.javaClass.simpleName)
            } finally {
                sending = false
            }
        }.start()
    }

    /** The report goes out; true when the server took it. Never throws. */
    private fun send(context: Context, prefs: android.content.SharedPreferences): Boolean {
        if (URL.isBlank() || TOKEN.isBlank()) return false
        val sentAt = System.currentTimeMillis()
        val id = prefs.getString(KEY_ID, null) ?: UUID.randomUUID().toString()
            .also { prefs.edit().putString(KEY_ID, it).apply() }
        val events = JSONArray()
        // The report continues after the line the last one ended with, whatever the clock said when
        // the lines were written (see DiagLog.sinceLine).
        val lines = DiagLog.eventsSince(context, sentAt - INTERVAL_MS * 2, prefs.getString(KEY_LAST_LINE, null))
        lines.forEach { events.put(it) }
        val body = JSONObject()
            .put("id", id)
            .put("sentAt", sentAt)
            .put("probe", DeviceProbe.collect(context))
            .put("crash", CrashLog.peek(context) ?: "")
            .put("events", events)
            .toString()
        if (body.length > MAX_BODY) {
            DiagLog.event("report_upload_fail", "too_large ${body.length}")
            return false // a flood stays on disk; the trim keeps the newest
        }
        // Wake-up / boot Wi-Fi often returns UnknownHostException for a few seconds after reporting
        // NET_CAPABILITY_INTERNET. Retry once briefly before logging a connection failure.
        for (attempt in 0..1) {
            val conn = (URL(URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 15_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("X-Report-Token", TOKEN)
            }
            try {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
                val code = conn.responseCode
                if (code in 200..299) {
                    CrashLog.markUploaded(context)
                    lines.lastOrNull()?.let { last -> prefs.edit().putString(KEY_LAST_LINE, last).apply() }
                    DiagLog.event("report_upload_ok", "", mapOf("events" to events.length().toString()))
                    return true
                } else {
                    DiagLog.event("report_upload_fail", "http $code")
                    return false
                }
            } catch (e: java.io.IOException) {
                if (attempt == 0 && e is java.net.UnknownHostException) {
                    runCatching { Thread.sleep(DNS_RETRY_WAIT_MS) }
                    continue
                }
                // Connect vs read: a dead DNS or blocked port reads differently from a slow server.
                val kind = if (e.message.orEmpty().contains("connect", ignoreCase = true) ||
                    e is java.net.ConnectException || e is java.net.UnknownHostException
                ) "connect" else "io"
                DiagLog.event("report_upload_fail", "$kind ${e.message ?: e.javaClass.simpleName}")
                return false
            } finally {
                conn.disconnect()
            }
        }
        return false
    }

    private fun online(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
