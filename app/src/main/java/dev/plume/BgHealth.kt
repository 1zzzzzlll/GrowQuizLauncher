package dev.plume

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.provider.Settings
import dev.plume.quiz.QuizPrefs

/**
 * Tracks whether the firmware repeatedly kills this process in the background (preventing alarms,
 * the LAN admin console, and watch tracking from staying alive while the desktop is covered).
 */
object BgHealth {
    private const val PREFS = "bg_health"
    private const val KEY_BOOT = "boot_count"
    private const val KEY_STARTS = "boot_starts"
    private const val KEY_RAPID = "rapid_restarts"
    private const val KEY_LAST_START_AT = "last_start_at"
    private const val KEY_ALARMS = "alarms_in_boot"
    private const val RAPID_WINDOW_MS = 10L * 60 * 1000L

    data class Snapshot(
        val bootStarts: Int,
        val rapidRestarts: Int,
        val alarmsInBoot: Int,
        val bgRestricted: Boolean,
        val standbyBucket: Int,
        val lastExitReason: String,
        val lastExitImportance: Int,
        val lastExitDesc: String,
        val frequentKills: Boolean,
    )

    /** Pure-JVM rule: flags firmwares that repeatedly kill the app with no background alarm surviving. */
    fun isFrequentKill(
        quizEnabled: Boolean,
        bootStarts: Int,
        alarmsInBoot: Int,
        rapidRestarts: Int,
    ): Boolean = quizEnabled && (rapidRestarts >= 2 || (bootStarts >= 4 && alarmsInBoot == 0))

    /** Maps Android 11+ ApplicationExitInfo reason codes to readable names without throwing. */
    fun exitReasonName(reason: Int): String = when (reason) {
        1 -> "EXIT_SELF"
        2 -> "SIGNALED"
        3 -> "LOW_MEMORY"
        4 -> "CRASH"
        5 -> "CRASH_NATIVE"
        6 -> "ANR"
        7 -> "INITIALIZATION_FAILURE"
        8 -> "PERMISSION_CHANGE"
        9 -> "EXCESSIVE_RESOURCE_USAGE"
        10 -> "USER_REQUESTED"
        11 -> "USER_STOPPED"
        12 -> "DEPENDENCY_DIED"
        13 -> "OTHER"
        14 -> "FREEZER"
        15 -> "PACKAGE_STATE_CHANGE"
        16 -> "PACKAGE_UPDATED"
        else -> "UNKNOWN($reason)"
    }

    private fun bootCount(context: Context): Int =
        runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1) }
            .getOrDefault(-1)

    fun noteAppStart(context: Context): Snapshot {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val boot = bootCount(app)
        val prevBoot = prefs.getInt(KEY_BOOT, -2)
        val now = System.currentTimeMillis()
        val sameBoot = boot >= 0 && boot == prevBoot
        val prevStart = if (sameBoot) prefs.getLong(KEY_LAST_START_AT, 0L) else 0L
        val starts = if (sameBoot) prefs.getInt(KEY_STARTS, 0) + 1 else 1
        val alarms = if (sameBoot) prefs.getInt(KEY_ALARMS, 0) else 0
        val quizOn = QuizPrefs(app).enabled
        val isRapid = quizOn && prevStart > 0L && now >= prevStart && (now - prevStart) < RAPID_WINDOW_MS
        val rapid = if (sameBoot) prefs.getInt(KEY_RAPID, 0) + (if (isRapid) 1 else 0) else 0
        prefs.edit()
            .putInt(KEY_BOOT, boot)
            .putInt(KEY_STARTS, starts)
            .putInt(KEY_RAPID, rapid)
            .putInt(KEY_ALARMS, alarms)
            .putLong(KEY_LAST_START_AT, now)
            .apply()
        return buildSnapshot(app, starts, rapid, alarms)
    }

    fun noteAlarmFired(context: Context) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val boot = bootCount(app)
        val prevBoot = prefs.getInt(KEY_BOOT, -2)
        val sameBoot = boot >= 0 && boot == prevBoot
        val alarms = if (sameBoot) prefs.getInt(KEY_ALARMS, 0) + 1 else 1
        val edit = prefs.edit().putInt(KEY_ALARMS, alarms)
        if (!sameBoot) {
            edit.putInt(KEY_BOOT, boot).putInt(KEY_STARTS, 1).putInt(KEY_RAPID, 0)
        }
        edit.apply()
    }

    fun isBackgroundRestricted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 28) return false
        return runCatching {
            context.getSystemService(ActivityManager::class.java)?.isBackgroundRestricted == true
        }.getOrDefault(false)
    }

    fun standbyBucket(context: Context): Int {
        if (Build.VERSION.SDK_INT < 28) return -1
        return runCatching {
            context.getSystemService(UsageStatsManager::class.java)?.appStandbyBucket ?: -1
        }.getOrDefault(-1)
    }

    fun snapshot(context: Context): Snapshot {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val boot = bootCount(app)
        val sameBoot = boot >= 0 && boot == prefs.getInt(KEY_BOOT, -2)
        val starts = if (sameBoot) prefs.getInt(KEY_STARTS, 0) else 0
        val rapid = if (sameBoot) prefs.getInt(KEY_RAPID, 0) else 0
        val alarms = if (sameBoot) prefs.getInt(KEY_ALARMS, 0) else 0
        return buildSnapshot(app, starts, rapid, alarms)
    }

    private fun buildSnapshot(app: Context, starts: Int, rapid: Int, alarms: Int): Snapshot {
        var exitReason = ""
        var exitImp = -1
        var exitDesc = ""
        if (Build.VERSION.SDK_INT >= 30) {
            runCatching {
                val info: ApplicationExitInfo? = app.getSystemService(ActivityManager::class.java)
                    ?.getHistoricalProcessExitReasons(app.packageName, 0, 1)
                    ?.firstOrNull()
                if (info != null) {
                    exitReason = exitReasonName(info.reason)
                    exitImp = info.importance
                    exitDesc = info.description.orEmpty().take(120)
                }
            }
        }
        val restricted = isBackgroundRestricted(app)
        val bucket = standbyBucket(app)
        val frequent = isFrequentKill(QuizPrefs(app).enabled, starts, alarms, rapid)
        return Snapshot(
            bootStarts = starts,
            rapidRestarts = rapid,
            alarmsInBoot = alarms,
            bgRestricted = restricted,
            standbyBucket = bucket,
            lastExitReason = exitReason,
            lastExitImportance = exitImp,
            lastExitDesc = exitDesc,
            frequentKills = frequent,
        )
    }
}
