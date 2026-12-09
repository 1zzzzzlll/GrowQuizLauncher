package dev.plume

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import dev.plume.quiz.QuizAlarmReceiver
import dev.plume.quiz.QuizGuardService
import dev.plume.quiz.QuizLock
import dev.plume.quiz.QuizMediaControl
import dev.plume.quiz.QuizPrefs
import dev.plume.quiz.WatchRules
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * How long the child watches, and the rest that follows.
 *
 * The counter asks the system every [WatchRules.TICK_MS] whether media is playing. That answer
 * needs no permission and no list of player packages, so it works on a set that never switched on
 * the accessibility service, and with whatever player the family uses. While the accessibility
 * service is on, the app in front is known as well: the time is then filed under that app, and a
 * silent game counts too. What is counted lands in files/tv_time.json, one bucket per day.
 *
 * The same samples drive the scheduled rest: when the continuous stretch reaches the length the
 * parents set, the rest page opens by itself (see [QuizPrefs.restEveryMinutes]).
 */
object TvWatch {
    private const val FILE = "tv_time.json"
    private const val PREFS = "grow_watch"
    private const val KEY_STREAK = "streak_ms"
    private const val KEY_LAST_WATCH = "last_watch_at"
    private const val KEY_AUTO_RESTS = "auto_rests"
    private const val KEY_AUTO_REST_AT = "auto_rest_last_at"
    private const val PERSIST_EVERY_MS = 60_000L
    private const val KEEP_DAYS = 400

    /** The first sample after the process starts or the screen comes on. */
    private const val FIRST_TICK_MS = 5_000L

    /** A dark screen needs no samples; this only notices that it came back (the screen receiver is faster). */
    private const val IDLE_TICK_MS = 5 * 60_000L

    private val handler = Handler(Looper.getMainLooper())
    private val dayKey = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    /** Guards the day bucket: the console reads it from its own request threads. */
    private val lock = Any()

    @Volatile private var app: Context? = null
    private var ticking = false
    private var tickGen = 0

    // The app in front, as the accessibility service or the desktop last reported it.
    @Volatile private var fgPkg: String? = null
    @Volatile private var fgAt = 0L // SystemClock.elapsedRealtime; 0 = none in this process
    @Volatile private var lastSoundAt = 0L // SystemClock.elapsedRealtime; 0 = nothing heard in this process

    // The continuous stretch, kept in wall-clock time so it survives a process restart.
    @Volatile private var streak = 0L
    @Volatile private var lastWatchAt = 0L
    @Volatile private var lastTickAt = 0L // wall clock of the last sample; 0 = the time before it is unknown
    @Volatile private var lastPersistAt = 0L
    private var stateDirty = false

    /** What the last sample saw, for the console: "audio", "app", "both", or "" while nothing counts. */
    @Volatile var source: String = ""
        private set

    private var today = HashMap<String, Long>() // bucket key -> ms, for the day being watched right now
    private var todayKey = ""
    private var dayDirty = false
    private var counted = false // the one-shot watch_counted report

    private val tick: Runnable = object : Runnable {
        override fun run() {
            ticking = false
            val context = app ?: return
            val interactive = try {
                sample(context)
            } catch (_: Exception) {
                true // a failed sample changes nothing; the next one is 30 seconds away
            }
            postTick(if (interactive) WatchRules.TICK_MS else IDLE_TICK_MS)
        }
    }

    /** Called once per process, from App.onCreate. Safe to call again: the first call wins. */
    fun start(context: Context) {
        val application = context.applicationContext
        if (app != null) return
        app = application
        val p = prefs(application)
        streak = p.getLong(KEY_STREAK, 0L)
        lastWatchAt = p.getLong(KEY_LAST_WATCH, 0L)
        // The screen coming back on is when watching resumes: sample again at once instead of
        // waiting out the slow idle rate. Nothing is known about the time in between.
        runCatching {
            application.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    lastTickAt = 0L
                    if (i.action == Intent.ACTION_SCREEN_ON) postTick(FIRST_TICK_MS)
                }
            }, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            })
        }
        postTick(FIRST_TICK_MS)
    }

    /** Puts the sampler back if it is not running; safe to call as often as wanted. */
    fun ensureTicking() {
        if (!ticking) postTick(FIRST_TICK_MS)
    }

    private fun postTick(delayMs: Long) {
        val gen = ++tickGen
        ticking = true
        handler.postDelayed({
            if (gen != tickGen) return@postDelayed // a newer request replaced this one
            tick.run()
        }, delayMs)
    }

    /**
     * One sample. Returns whether the screen is on (a dark one is sampled slowly).
     *
     * Sound is asked first and always. The app in front is only trusted for a while after it
     * opened or after sound was heard ([WatchRules.FG_GRACE_MS]): a player left on its end screen
     * all afternoon must not count as an afternoon of watching.
     */
    private fun sample(context: Context): Boolean {
        val interactive = context.getSystemService(PowerManager::class.java)?.isInteractive ?: true
        if (!interactive) return false
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        val own = QuizGuardService.uiVisible
        val playing = !own && externalPlaying(context)
        if (playing) lastSoundAt = elapsed
        val pkg = fgPkg
        val appInFront = WatchRules.foregroundCounts(
            hasApp = pkg != null,
            sinceEventMs = if (fgAt > 0L) elapsed - fgAt else Long.MAX_VALUE,
            sinceSoundMs = if (lastSoundAt > 0L) elapsed - lastSoundAt else -1L,
        )
        val watching = WatchRules.isWatching(interactive, own, playing, appInFront)
        source = when {
            !watching -> ""
            playing && appInFront -> "both"
            playing -> "audio"
            else -> "app"
        }
        val credit = WatchRules.creditedMs(lastTickAt, now, watching)
        lastTickAt = now
        val before = streak
        streak = WatchRules.streakMs(streak, credit, lastWatchAt, now)
        if (credit > 0L) {
            lastWatchAt = now
            accrue(credit, WatchRules.bucketKey(appInFront, pkg), now)
            if (!counted) {
                // Proof in the report that the new counter works on this set, and through which sign.
                counted = true
                DiagLog.event(
                    "watch_counted", pkg ?: "",
                    mapOf("sig" to source, "a11y" to (HomeOverride.running != null).toString()),
                )
            }
        }
        if (streak != before) stateDirty = true
        maybePersist(context, now)
        maybeRest(context, now)
        // The rest the schedule just opened, or a parent's: its page must still be up.
        dev.plume.quiz.RestGuard.check(context, "watch")
        return true
    }

    private fun externalPlaying(context: Context): Boolean {
        val am = context.getSystemService(AudioManager::class.java) ?: return false
        // The same reading the quiz page uses to pause the video: the players the system lists as
        // started, minus our own speech.
        return runCatching { QuizMediaControl.isExternalMediaPlaying(am) }.getOrDefault(false)
    }

    /** Opens the rest page once the continuous stretch reached the setting the parents made. */
    private fun maybeRest(context: Context, now: Long) {
        val prefs = QuizPrefs(context)
        val session = QuizLock.sessionActive(
            quizActive = prefs.quizActive,
            restGuard = prefs.restGuard,
            restUntil = prefs.restUntil,
            now = now,
            restForced = prefs.restForced,
        )
        if (!WatchRules.dueForRest(prefs.restScheduleEnabled, session, streak, prefs.restEveryMinutes)) return
        val minutes = prefs.restLengthMinutes
        val watched = streak
        prefs.startAutoRest(minutes, now)
        // The rest is taken: the next one counts from zero.
        streak = 0L
        lastWatchAt = 0L
        persistState(context)
        val p = prefs(context)
        p.edit().putInt(KEY_AUTO_RESTS, p.getInt(KEY_AUTO_RESTS, 0) + 1).putLong(KEY_AUTO_REST_AT, now).apply()
        DiagLog.event(
            "rest_auto", "$minutes min",
            mapOf(
                "watchedMin" to (watched / 60_000L).toString(),
                "every" to prefs.restEveryMinutes.toString(),
                "sig" to source,
            ),
        )
        QuizGuardService.sync(context)
        QuizAlarmReceiver.openQuiz(context, resting = true)
    }

    /**
     * Called on every window change ([HomeOverride]) and when the desktop opens an app, with the
     * package now in front. A volume bar or a keyboard sits over the app in front and says nothing
     * about it, so those are ignored. Our own page, a launcher or a settings screen ends the
     * app's turn: nobody is watching while they are up.
     */
    fun noteForeground(context: Context, pkg: String?) {
        val p = pkg?.trim().orEmpty()
        if (p.isEmpty() || p in dev.plume.quiz.AppBlockRules.TRANSIENT_OVERLAY_PKGS) return
        if (QuizReturn.isInputMethod(context, p)) return
        if (p != context.packageName && QuizReturn.isContentApp(context, p)) {
            fgPkg = p
            fgAt = SystemClock.elapsedRealtime()
        } else {
            fgPkg = null
            fgAt = 0L
        }
    }

    /** Adds the time to the day bucket, switching buckets at midnight. */
    private fun accrue(delta: Long, key: String, now: Long) {
        synchronized(lock) {
            val day = day(now)
            if (day != todayKey) {
                persistDayLocked() // the day that just ended goes to disk before the new bucket starts
                todayKey = day
                // The new day may already have a bucket on disk (the process came back after midnight).
                today = HashMap(readDay(day) ?: emptyMap())
            }
            today[key] = (today[key] ?: 0L) + delta
            dayDirty = true
        }
    }

    private fun maybePersist(context: Context, now: Long) {
        val due = synchronized(lock) { (dayDirty || stateDirty) && now - lastPersistAt >= PERSIST_EVERY_MS }
        if (due) persist(context)
    }

    /** Writes everything that is not on disk yet; HomeOverride calls this from onUnbind/onDestroy. */
    fun flush(context: Context) = persist(context)

    private fun persist(context: Context) {
        synchronized(lock) { persistDayLocked() }
        persistState(context)
    }

    private fun persistState(context: Context) {
        try {
            prefs(context).edit().putLong(KEY_STREAK, streak).putLong(KEY_LAST_WATCH, lastWatchAt).apply()
            stateDirty = false
        } catch (_: Exception) {
            // tried again on the next flush
        }
    }

    /** Writes the day bucket into tv_time.json, keeping only the newest days. Call with [lock] held. */
    private fun persistDayLocked() {
        val context = app ?: return
        try {
            if (todayKey.isNotEmpty()) {
                val file = file(context)
                val root = if (file.exists()) {
                    JSONObject(file.readText(Charsets.UTF_8))
                } else {
                    JSONObject()
                }
                val days = root.optJSONObject("days") ?: JSONObject().also { root.put("days", it) }
                if (today.isNotEmpty() || days.has(todayKey)) {
                    val day = JSONObject()
                    for ((key, ms) in today) day.put(key, ms)
                    days.put(todayKey, day)
                }
                val keys = days.keys().asSequence().toMutableList()
                if (keys.size > KEEP_DAYS) {
                    keys.sorted().take(keys.size - KEEP_DAYS).forEach { days.remove(it) }
                }
                val tmp = File(context.filesDir, "$FILE.tmp")
                tmp.writeText(root.toString(), Charsets.UTF_8)
                if (!tmp.renameTo(file)) {
                    file.writeText(root.toString(), Charsets.UTF_8)
                    tmp.delete()
                }
            }
            dayDirty = false
            stateDirty = false
            lastPersistAt = System.currentTimeMillis()
        } catch (_: Exception) {
            // tracking must never disturb watching TV: a failed write is retried on the next flush
        }
    }

    /** The day's buckets as they are on disk; null when the file has nothing for that day. */
    private fun readDay(day: String): Map<String, Long>? {
        val context = app ?: return null
        val file = file(context)
        if (!file.exists()) return null
        val buckets = JSONObject(file.readText(Charsets.UTF_8)).optJSONObject("days")?.optJSONObject(day) ?: return null
        val out = HashMap<String, Long>()
        for (key in buckets.keys()) out[key] = buckets.optLong(key)
        return out
    }

    /** Milliseconds watched on each recorded day: "2026-12-03" -> total ms. Includes what is not on disk yet. */
    fun minutesByDay(context: Context): Map<String, Long> {
        val result = HashMap<String, Long>()
        try {
            val file = file(context)
            if (file.exists()) {
                val days = JSONObject(file.readText(Charsets.UTF_8)).optJSONObject("days")
                if (days != null) {
                    for (key in days.keys()) {
                        val day = days.optJSONObject(key) ?: continue
                        var total = 0L
                        for (app in day.keys()) total += day.optLong(app)
                        result[key] = total
                    }
                }
            }
        } catch (_: Exception) {
        }
        synchronized(lock) {
            if (todayKey.isNotEmpty() && today.isNotEmpty()) {
                var total = 0L
                for (ms in today.values) total += ms
                result[todayKey] = total
            }
        }
        return result
    }

    /** The continuous stretch right now, in ms: what the scheduled rest counts. */
    fun streakMs(): Long = streak

    /** Time filed so far today, in ms. */
    fun todayMs(context: Context): Long = minutesByDay(context)[day(System.currentTimeMillis())] ?: 0L

    /** How often the schedule opened the rest page, and when it last did. */
    fun autoRests(context: Context): Int = prefs(context).getInt(KEY_AUTO_RESTS, 0)

    fun autoRestLastAt(context: Context): Long = prefs(context).getLong(KEY_AUTO_REST_AT, 0L)

    /** The stretch starts over: a rest was taken, or the parents changed the plan. */
    fun resetStreak(context: Context) {
        streak = 0L
        lastWatchAt = 0L
        persistState(context)
    }

    private fun day(now: Long): String =
        Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate().format(dayKey)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun file(context: Context) = File(context.applicationContext.filesDir, FILE)
}
