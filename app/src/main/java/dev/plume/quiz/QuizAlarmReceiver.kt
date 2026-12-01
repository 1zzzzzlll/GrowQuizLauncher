package dev.plume.quiz

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import dev.plume.DiagLog
import dev.plume.Vendor

class QuizAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = QuizPrefs(context)
        if (!prefs.enabled) return
        // GrowQuiz: one alarm, two deliveries on some firmware (see QuizLock.duplicateAlarm). The
        // second would reschedule, pop the page again and count as a second alarm in the report.
        if (QuizLock.duplicateAlarm(prefs.lastAlarmAt, System.currentTimeMillis())) return
        // GrowQuiz: read the due time before rescheduling overwrites it, so the event can say how
        // late the alarm really was — the number that tells an inexact fallback from a broken alarm.
        val due = prefs.nextTriggerAt
        // Schedule first so an unanswered or interrupted quiz never disables future sessions.
        QuizScheduler.reschedule(context)
        // GrowQuiz: the alarm wakes this process anyway, so a TV nobody opens still reports on
        // schedule — day-one data showed most devices only ever started once.
        dev.plume.ReportUpload.maybeUpload(context)
        OnlineBankStore.ensureStarted(context)
        // GrowQuiz: judge the previous alarm before this one overwrites its timestamp — a fired
        // alarm that never produced a quiz_open was swallowed silently (background-start rules
        // throw nothing), and only this look-back can see it.
        auditSwallowed(context)
        val interactive = context.getSystemService(PowerManager::class.java)?.isInteractive ?: true
        val kv = mutableMapOf<String, String>()
        if (due > 0) kv["lateMs"] = (System.currentTimeMillis() - due).toString()
        if (!QuizLock.shouldOpenOnAlarm(interactive, resting = false)) {
            kv["sleep"] = "1"
            DiagLog.event("alarm_fired", "", kv)
            return
        }
        prefs.lastAlarmAt = System.currentTimeMillis()
        // GrowQuiz: the report pairs this event with QuizActivity's quiz_open; an alarm_fired with
        // no quiz_open soon after means the firmware swallowed the start (background-start rules).
        DiagLog.event("alarm_fired", "", kv)
        // Give the bundled neural voice a head start while the activity window opens.
        dev.plume.voice.Voice.warm(context)
        openQuiz(context)
    }

    companion object {
        private const val CHANNEL = "quiz_alarm"

        /** Shared with QuizActivity, which cancels the alarm notification once the page is on screen. */
        const val NOTIFICATION_ID = 9

        /** Opens a question or a parent-timed rest directly, with the alarm notification as the fallback. */
        fun openQuiz(context: Context, resting: Boolean = false) {
            if (!QuizLock.shouldRelaunchForAlarm(QuizActivity.isForeground, resting)) {
                // Already visibly on screen: record proof for PopupAudit without bouncing singleTask
                // through onPause/onNewIntent/onResume (which caused fake snapback_ok storms).
                QuizPrefs(context).lastQuizOpenAt = System.currentTimeMillis()
                DiagLog.event("quiz_open", "", mapOf("reuse" to "1", "fg" to "1"))
                context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
                return
            }
            QuizActivity.markExpectedIntent()
            try {
                context.startActivity(
                    Intent(context, QuizActivity::class.java).addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
                    ),
                )
            } catch (e: Exception) {
                DiagLog.event("quiz_popup_blocked", e.message ?: e.javaClass.simpleName)
            }
            // A direct start throws nothing when Android silently drops it. The full-screen intent is
            // the path an alarm (or a parent command) can use from the background on Android 10+.
            notifyFullScreen(context, resting)
        }

        private fun notifyFullScreen(context: Context, resting: Boolean) {
            try {
                val nm = context.getSystemService(NotificationManager::class.java) ?: return
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, "答题提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                        description = "到点弹出答题页面"
                        setSound(null, null)
                        enableVibration(false)
                        lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    },
                )
                val open = PendingIntent.getActivity(
                    context, 2,
                    Intent(context, QuizActivity::class.java).addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP,
                    ),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val notification = Notification.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentTitle(if (resting) "该休息了" else "该答题了")
                    .setContentText(if (resting) "休息结束后即可继续" else "答对一题后即可继续")
                    .setCategory(Notification.CATEGORY_ALARM)
                    .setPriority(Notification.PRIORITY_MAX)
                    .setContentIntent(open)
                    .setFullScreenIntent(open, true)
                    .setAutoCancel(true)
                    .build()
                nm.notify(NOTIFICATION_ID, notification)
            } catch (e: Exception) {
                DiagLog.event("quiz_popup_blocked", "fullscreen:" + (e.message ?: e.javaClass.simpleName))
            }
        }

        /**
         * Writes quiz_popup_blocked("silent") when the last alarm on record never produced a
         * quiz_open. Called from here and from App.onCreate, so a TV whose alarms stop entirely
         * still reports the miss the next time any part of the app runs.
         */
        fun auditSwallowed(context: Context) {
            val prefs = QuizPrefs(context)
            val now = System.currentTimeMillis()
            val missed = PopupAudit.swallowed(
                prefs.lastAlarmAt, prefs.lastQuizOpenAt, prefs.popupLoggedFor, now,
            ) ?: return
            prefs.popupLoggedFor = missed
            DiagLog.event(
                "quiz_popup_blocked",
                "silent",
                mapOf(
                    "vendor" to Vendor.current,
                    "overlay" to Settings.canDrawOverlays(context).toString(),
                    "sdk" to Build.VERSION.SDK_INT.toString(),
                    "ageMin" to ((now - missed) / 60_000L).toString(),
                    // GrowQuiz: a session flag left open means a page exists somewhere but never came
                    // to the front; a clear one means the start was dropped outright. Two different
                    // faults that read the same in a report without this field.
                    "active" to prefs.quizActive.toString(),
                ),
            )
        }
    }
}
