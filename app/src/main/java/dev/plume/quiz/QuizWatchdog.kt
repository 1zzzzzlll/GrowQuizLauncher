package dev.plume.quiz

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import dev.plume.DiagLog

/**
 * Puts the quiz alarm back after a reboot that nobody told the app about, and catches up when a
 * firmware drops AlarmManager while the TV is awake.
 *
 * A reboot clears every alarm. The app re-schedules from BOOT_COMPLETED, but some firmwares never
 * deliver that broadcast to a third-party app — a Huawei vision screen sat silent for 21 hours after
 * a reboot and only recovered when someone opened the app by hand. A job that the system itself
 * persists is restored at boot without the app receiving anything, so this is the way back in that
 * does not depend on the firmware's goodwill.
 *
 * It is a watchdog, not a scheduler: it only acts when the alarm it can see is wrong or gone
 * (see [QuizLock.alarmLost]), so a healthy schedule is never pushed forward. When an alarm armed
 * during this boot is genuinely overdue while the screen is on (seen on Hisense VIDAA and Konka
 * V812), it also opens the missed quiz instead of silently pushing the deadline forward forever.
 */
class QuizWatchdog : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        val ctx = applicationContext
        try {
            val prefs = QuizPrefs(ctx)
            val now = System.currentTimeMillis()
            val uptime = SystemClock.elapsedRealtime()
            val bootAt = now - uptime
            val due = prefs.nextTriggerAt
            val lastSched = prefs.lastScheduleAt
            val session = QuizLock.sessionActive(
                quizActive = prefs.quizActive,
                restGuard = prefs.restGuard,
                restUntil = prefs.restUntil,
                now = now,
                restForced = prefs.restForced,
            )
            if (prefs.enabled) {
                if (QuizLock.alarmLost(now, bootAt, due, lastSched)) {
                    val interactive = ctx.getSystemService(PowerManager::class.java)?.isInteractive ?: true
                    val catchUp = QuizLock.watchdogCatchUp(now, bootAt, due, lastSched, interactive, session)
                    QuizScheduler.reschedule(ctx)
                    // lateMin: how long the due time was already behind. 0 means the alarm was only
                    // cleared by the reboot and the quiz is not late yet.
                    val late = if (due in 1..now) (now - due) / 60_000L else 0L
                    DiagLog.event(
                        "alarm_restored",
                        if (catchUp) "catchup" else "",
                        mapOf("lateMin" to late.toString(), "uptimeMin" to (uptime / 60_000L).toString()),
                    )
                    if (catchUp) {
                        dev.plume.voice.Voice.warm(ctx)
                        QuizAlarmReceiver.auditSwallowed(ctx)
                        prefs.lastAlarmAt = now
                        QuizAlarmReceiver.openQuiz(ctx)
                    }
                }
                OnlineBankStore.ensureStarted(ctx)
            }
            // The guard is what keeps the process alive until the next question, and what keeps a
            // background launcher out of the freezer so the watch counter keeps sampling: after a
            // reboot or a kill nothing else has started it (see QuizGuardService). A job is one of
            // the moments the system allows that start from the background.
            if (QuizLock.guardWanted(prefs.enabled, prefs.restScheduleEnabled, session)) {
                QuizGuardService.sync(ctx)
            }
            // A rest that was owed when the process died still is: the page has to come back.
            RestGuard.check(ctx, "job")
            // The process may have been started here for the first time since a kill: the watch
            // counter samples only while the process lives, so put it back if it is not running.
            dev.plume.TvWatch.ensureTicking()
        } catch (e: Exception) {
            DiagLog.event("alarm_restore_fail", e.message ?: e.javaClass.simpleName)
        }
        jobFinished(params, false)
        return true
    }

    /** True: a periodic job must ask to be kept, or the system drops it after this run. */
    override fun onStopJob(params: JobParameters?): Boolean = true

    companion object {
        private const val JOB_ID = 4108

        /** Android's floor for a periodic job. A missed quiz can be up to this late; never lost. */
        private const val PERIOD_MS = 15 * 60 * 1000L

        /** Delay before one retry when schedule() hits a transient "No such service" during install/boot. */
        private const val RETRY_DELAY_MS = 5_000L

        @Volatile private var retryPosted = false

        /**
         * Registers the watchdog once. Persisted, so the system restores it after every reboot even
         * when BOOT_COMPLETED never reaches the app. Safe to call from anywhere and as often as
         * wanted: an existing job is left alone, so its period is not restarted on every process start.
         */
        fun ensure(context: Context) = scheduleJob(context.applicationContext, allowRetry = true)

        private fun scheduleJob(app: Context, allowRetry: Boolean) {
            val js = app.getSystemService(JobScheduler::class.java) ?: return
            if (js.allPendingJobs.any { it.id == JOB_ID }) return
            val info = JobInfo.Builder(JOB_ID, ComponentName(app, QuizWatchdog::class.java))
                .setPeriodic(PERIOD_MS)
                .setPersisted(true)
                .build()
            try {
                js.schedule(info)
            } catch (e: Exception) {
                // Seen once on Skyworth during package replacement ("No such service"): retry once
                // shortly after before treating it as a permanent registration failure.
                if (allowRetry && !retryPosted) {
                    retryPosted = true
                    Handler(Looper.getMainLooper()).postDelayed(
                        { scheduleJob(app, allowRetry = false) },
                        RETRY_DELAY_MS,
                    )
                } else {
                    DiagLog.event("alarm_restore_fail", "job:" + (e.message ?: e.javaClass.simpleName))
                }
            }
        }
    }
}
