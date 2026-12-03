package dev.plume.quiz

/**
 * How long the child has been watching, and when a scheduled rest starts.
 *
 * Kept free of Android classes so every rule runs under plain unit tests. The first watch counter
 * waited for accessibility events naming one of a handful of known player packages, and on most
 * sets it stayed at zero for good: the service was never switched on, or the set watched with a
 * player that was not on the list. The counter is now a sampler instead. Every [TICK_MS] it asks
 * the system whether media is playing and whether another app is in front (see
 * [dev.plume.TvWatch]), and the rules below turn those answers into time.
 */
object WatchRules {

    /** How often the device is asked whether something is playing. */
    const val TICK_MS = 30_000L

    /**
     * The longest gap between two samples that still counts as one watched stretch. A longer gap
     * means the process was asleep or gone and nobody looked in between, so that time is unknown.
     */
    const val MAX_GAP_MS = 3 * TICK_MS

    /**
     * A pause this long ends the "continuous" stretch. A child who stays away longer starts a new
     * one, and the scheduled rest counts from zero again.
     */
    const val BREAK_RESET_MS = 10 * 60_000L

    /**
     * How long the app in front counts on its own, without sound. A player that stopped making
     * noise is paused, buffering, or sitting on its end screen. The first two deserve a short
     * grace; the last one must not run the counter up all afternoon.
     */
    const val FG_GRACE_MS = 5 * 60_000L

    /** Bucket for time that was heard but not attributed to any app (no accessibility service). */
    const val UNKNOWN_APP = "audio"

    const val EVERY_MIN = 5
    const val EVERY_MAX = 180
    const val LENGTH_MIN = 1
    const val LENGTH_MAX = 60
    const val DEFAULT_EVERY = 30
    const val DEFAULT_LENGTH = 10

    /** Bucket keys are package names; a malformed window event must not become a giant key. */
    private const val MAX_KEY = 120

    /**
     * Whether one sample means "the child is watching".
     *
     * Sound is the primary sign: it works without the accessibility service and for every player.
     * The app in front is the second sign, for a silent game or a player still loading. Our own
     * page in front means nobody watches: the desktop can run a muted video wallpaper, which the
     * system reports as a playing player.
     */
    fun isWatching(
        screenInteractive: Boolean,
        ownForeground: Boolean,
        playing: Boolean,
        appInFront: Boolean,
    ): Boolean = screenInteractive && !ownForeground && (playing || appInFront)

    /**
     * Whether the app remembered as in front still counts. [sinceEventMs] is how long ago its
     * window opened or the desktop launched it; [sinceSoundMs] is how long ago media was last
     * heard, or -1 when nothing was heard in this process. Sound keeps an app alive, so a player
     * between two episodes or in an ad break is not cut off.
     */
    fun foregroundCounts(hasApp: Boolean, sinceEventMs: Long, sinceSoundMs: Long): Boolean {
        if (!hasApp) return false
        if (sinceEventMs in 0 until FG_GRACE_MS) return true
        return sinceSoundMs in 0 until FG_GRACE_MS
    }

    /** How much of the time since the last sample counts as watched. */
    fun creditedMs(lastTickAt: Long, now: Long, watching: Boolean): Long {
        if (!watching || lastTickAt <= 0L) return 0L
        val gap = now - lastTickAt
        if (gap <= 0L) return 0L
        return minOf(gap, MAX_GAP_MS)
    }

    /**
     * The continuous stretch after one sample. Watching adds the credited time. Not watching keeps
     * the stretch only until the pause reaches [BREAK_RESET_MS]; from there it starts over.
     */
    fun streakMs(streakMs: Long, creditedMs: Long, lastWatchAt: Long, now: Long): Long {
        if (creditedMs > 0L) return streakMs + creditedMs
        if (lastWatchAt > 0L && now - lastWatchAt >= BREAK_RESET_MS) return 0L
        return streakMs
    }

    /** Whether the scheduled rest starts with this sample. An open question or rest blocks a second one. */
    fun dueForRest(enabled: Boolean, sessionActive: Boolean, streakMs: Long, everyMinutes: Int): Boolean =
        enabled && !sessionActive && everyMinutes >= EVERY_MIN && streakMs >= everyMinutes * 60_000L

    /** Minutes of watching between two rests; the shortest a parent can set is [EVERY_MIN]. */
    fun normalizeEvery(minutes: Int): Int = minutes.coerceIn(EVERY_MIN, EVERY_MAX)

    /** Minutes a scheduled rest lasts; the shortest is [LENGTH_MIN]. */
    fun normalizeLength(minutes: Int): Int = minutes.coerceIn(LENGTH_MIN, LENGTH_MAX)

    /** The day bucket the credited time goes to: the app that was in front, or "audio" when unknown. */
    fun bucketKey(appInFront: Boolean, pkg: String?): String =
        if (appInFront && !pkg.isNullOrBlank()) pkg.take(MAX_KEY) else UNKNOWN_APP
}
