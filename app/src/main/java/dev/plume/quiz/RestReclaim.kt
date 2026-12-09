package dev.plume.quiz

/**
 * When an owed rest that has lost its page is opened again, and how often.
 *
 * Kept off Android so the pacing can be tested. The page brings itself back within a second while
 * it is alive, so a relaunch from outside waits [graceMs] first. A TV whose launcher keeps closing
 * the page then gets the next attempt after a gap that doubles up to [maxGapMs].
 */
class RestReclaim(
    private val graceMs: Long = GRACE_MS,
    private val firstGapMs: Long = FIRST_GAP_MS,
    private val maxGapMs: Long = MAX_GAP_MS,
) {
    private var goneSince = 0L // elapsedRealtime the page was first seen gone; 0 = it is not gone now
    private var lastAttemptAt = 0L
    private var attempts = 0

    /**
     * One look. Returns how long the page has been gone (ms) when it should be opened again now,
     * or null when nothing is to be done. [missing] false means the page is in front, the rest is
     * over or the screen is dark: the next loss starts from the grace again.
     */
    @Synchronized
    fun tick(now: Long, missing: Boolean): Long? {
        if (!missing) {
            goneSince = 0L
            lastAttemptAt = 0L
            attempts = 0
            return null
        }
        if (goneSince == 0L) {
            goneSince = now
            return null
        }
        val gone = now - goneSince
        if (gone < graceMs) return null
        if (lastAttemptAt != 0L && now - lastAttemptAt < gapMs()) return null
        lastAttemptAt = now
        attempts++
        return gone
    }

    /** Wait after attempt number [attempts]: the first gap, doubled each time, never past the cap. */
    private fun gapMs(): Long {
        var gap = firstGapMs
        repeat((attempts - 1).coerceIn(0, 60)) {
            if (gap >= maxGapMs) return maxGapMs
            gap *= 2
        }
        return gap.coerceAtMost(maxGapMs)
    }

    companion object {
        /** The page's own watchdog has had its turn by now (its retries reach 4 s). */
        const val GRACE_MS = 2_000L

        /** Wait before the second attempt; later ones double. */
        const val FIRST_GAP_MS = 5_000L

        /** A page the firmware will not let stay is asked for at most this often. */
        const val MAX_GAP_MS = 60_000L
    }
}
