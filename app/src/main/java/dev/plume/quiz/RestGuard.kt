package dev.plume.quiz

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import dev.plume.DiagLog

/**
 * Opens the rest page again when a rest is still owed and the page is gone.
 *
 * The page used to guard itself only: the watchdog that brings it back runs inside QuizActivity and
 * ends with it. Whatever closes the page from outside — a launcher cleaning up after a Home press,
 * a system that removes the task — left the rest owed and nothing on screen, until the next alarm.
 *
 * Nothing here decides when a rest starts or ends; that stays with the page and the console. This
 * only makes sure an owed rest has a page. It is asked from the guard service while that runs, from
 * every watch sample, and from the watchdog job that runs after a reboot or a kill.
 */
object RestGuard {
    private val reclaim = RestReclaim()
    private var power: PowerManager? = null

    /** One look. [source] names who asked, for the report. Safe to call as often as wanted. */
    fun check(context: Context, source: String) {
        val app = context.applicationContext
        val prefs = QuizPrefs(app)
        val owed = QuizLock.restOwed(prefs.restGuard, prefs.restForced, prefs.restUntil, System.currentTimeMillis())
        val missing = owed && QuizLock.restPageMissing(
            restOwed = true,
            pageForeground = QuizActivity.isForeground,
            screenInteractive = interactive(app),
            reminderUp = BlockedAppActivity.isForeground,
        )
        val gone = reclaim.tick(SystemClock.elapsedRealtime(), missing) ?: return
        DiagLog.event("rest_reclaim", source, mapOf("gone" to (gone / 1_000L).toString()))
        QuizAlarmReceiver.openQuiz(app, resting = true)
    }

    private fun interactive(app: Context): Boolean =
        (power ?: app.getSystemService(PowerManager::class.java)?.also { power = it })?.isInteractive ?: true
}
