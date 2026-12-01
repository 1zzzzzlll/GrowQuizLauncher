package dev.plume

import android.content.Context
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Records the last uncaught crash in SharedPreferences. The web console's /api/status exposes it,
 * and the launcher shows it once on the next start — a TV has no logcat within reach.
 */
object CrashLog {
    private const val PREFS = "crash_log"
    private const val KEY_TRACE = "trace"
    private const val KEY_AT = "at"
    private const val KEY_SHOWN_AT = "shown_at"
    private const val KEY_UPLOADED_AT = "uploaded_at"
    private const val MAX_CHARS = 6000

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val w = StringWriter()
                error.printStackTrace(PrintWriter(w))
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putLong(KEY_AT, System.currentTimeMillis())
                    .putString(KEY_TRACE, "[${thread.name}]\n$w".take(MAX_CHARS))
                    .commit()
                // The daily report carries this home; the preferences copy is for the web console.
                DiagLog.event("crash", "[${thread.name}] $w".take(400))
            } catch (e: Exception) {
            }
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        }
    }

    /** Pure-JVM rule: a stored crash should be shown once when newer than the last acknowledged crash. */
    internal fun shouldShow(crashAt: Long, shownAt: Long): Boolean = crashAt > 0L && crashAt > shownAt

    /** Pure-JVM rule: a stored crash still needs to reach the server when newer than the last upload. */
    internal fun shouldUpload(crashAt: Long, uploadedAt: Long): Boolean = crashAt > 0L && crashAt > uploadedAt

    /** The stored crash, with its time; null when there is none. Does not clear it. */
    fun peek(context: Context): String? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val trace = p.getString(KEY_TRACE, null) ?: return null
        val at = p.getLong(KEY_AT, 0L)
        val when_ = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(at))
        return "$when_\n$trace"
    }

    /** The stored crash only when the TV dialog has not surfaced it yet. */
    fun peekUnshown(context: Context): String? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val at = p.getLong(KEY_AT, 0L)
        if (!shouldShow(at, p.getLong(KEY_SHOWN_AT, 0L))) return null
        return peek(context)
    }

    /** Marks the crash dialog acknowledged without erasing the full trace before [ReportUpload] sends it. */
    fun markShown(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val at = p.getLong(KEY_AT, 0L)
        if (at > 0L) p.edit().putLong(KEY_SHOWN_AT, at).apply()
    }

    /** True when a crash has not been included in a successful compatibility report upload yet. */
    fun hasUnuploaded(context: Context): Boolean {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p.getString(KEY_TRACE, null).isNullOrEmpty()) return false
        return shouldUpload(p.getLong(KEY_AT, 0L), p.getLong(KEY_UPLOADED_AT, 0L))
    }

    /** Marks the current stored crash as uploaded so it no longer bypasses the report throttle. */
    fun markUploaded(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val at = p.getLong(KEY_AT, 0L)
        if (at > 0L) p.edit().putLong(KEY_UPLOADED_AT, at).apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
