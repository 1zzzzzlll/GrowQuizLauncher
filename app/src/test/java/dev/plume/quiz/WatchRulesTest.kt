package dev.plume.quiz

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchRulesTest {
    private val min = 60_000L

    // ---- isWatching: what one sample means ----

    @Test
    fun `sound alone is watching`() {
        assertTrue(WatchRules.isWatching(true, ownForeground = false, playing = true, appInFront = false))
    }

    // The desktop can run a muted video wallpaper, which the system lists as a playing player.
    // Our own page in front therefore never counts, whatever the audio service says.
    @Test
    fun `our own page in front is not watching even with a muted wallpaper`() {
        assertFalse(WatchRules.isWatching(true, ownForeground = true, playing = true, appInFront = true))
    }

    @Test
    fun `a dark screen is not watching`() {
        assertFalse(WatchRules.isWatching(screenInteractive = false, ownForeground = false, playing = true, appInFront = true))
    }

    // A silent game: no sound anywhere, but an app the child sits in.
    @Test
    fun `a silent app in front is watching`() {
        assertTrue(WatchRules.isWatching(true, ownForeground = false, playing = false, appInFront = true))
    }

    @Test
    fun `nothing playing on the desktop is not watching`() {
        assertFalse(WatchRules.isWatching(true, ownForeground = false, playing = false, appInFront = false))
    }

    // ---- foregroundCounts: how long the app in front counts without sound ----

    @Test
    fun `no app in front never counts`() {
        assertFalse(WatchRules.foregroundCounts(hasApp = false, sinceEventMs = 1_000L, sinceSoundMs = -1L))
    }

    // A player still loading its first frame is silent; it must not be dropped.
    @Test
    fun `an app that just opened counts while silent`() {
        assertTrue(WatchRules.foregroundCounts(hasApp = true, sinceEventMs = 10_000L, sinceSoundMs = -1L))
    }

    // An hour into a film the window event is long gone; the sound keeps the app alive.
    @Test
    fun `recent sound keeps an old app alive`() {
        assertTrue(WatchRules.foregroundCounts(hasApp = true, sinceEventMs = 60 * min, sinceSoundMs = min))
    }

    // The player sits on its end screen all afternoon: nobody is watching any more.
    @Test
    fun `an old app with no sound for longer than the grace is not watching`() {
        assertFalse(WatchRules.foregroundCounts(hasApp = true, sinceEventMs = 60 * min, sinceSoundMs = 6 * min))
    }

    @Test
    fun `an old app that never made sound is not watching`() {
        assertFalse(WatchRules.foregroundCounts(hasApp = true, sinceEventMs = 60 * min, sinceSoundMs = -1L))
    }

    @Test
    fun `the grace boundary is inclusive on the counting side`() {
        assertTrue(WatchRules.foregroundCounts(hasApp = true, sinceEventMs = WatchRules.FG_GRACE_MS - 1, sinceSoundMs = -1L))
        assertFalse(WatchRules.foregroundCounts(hasApp = true, sinceEventMs = WatchRules.FG_GRACE_MS, sinceSoundMs = -1L))
        assertTrue(WatchRules.foregroundCounts(hasApp = true, sinceEventMs = WatchRules.FG_GRACE_MS, sinceSoundMs = WatchRules.FG_GRACE_MS - 1))
    }

    // ---- creditedMs: how much of the gap since the last sample counts ----

    @Test
    fun `the first sample credits nothing`() {
        assertEquals(0L, WatchRules.creditedMs(lastTickAt = 0L, now = 1_000_000L, watching = true))
    }

    @Test
    fun `a regular tick credits the whole interval`() {
        assertEquals(30_000L, WatchRules.creditedMs(lastTickAt = 1_000_000L, now = 1_030_000L, watching = true))
    }

    // The process slept or was gone for an hour: what played in between is unknown, so only a
    // token stretch is credited and the rest of the hour stays out of the report.
    @Test
    fun `a long gap is capped`() {
        assertEquals(WatchRules.MAX_GAP_MS, WatchRules.creditedMs(lastTickAt = 1_000_000L, now = 1_000_000L + 60 * min, watching = true))
    }

    @Test
    fun `not watching credits nothing`() {
        assertEquals(0L, WatchRules.creditedMs(lastTickAt = 1_000_000L, now = 1_030_000L, watching = false))
    }

    // A clock set back by hand (or by a TV's time sync) must never produce negative or odd time.
    @Test
    fun `a clock that went backwards credits nothing`() {
        assertEquals(0L, WatchRules.creditedMs(lastTickAt = 1_000_000L, now = 999_000L, watching = true))
    }

    // ---- streakMs: the continuous stretch ----

    @Test
    fun `watching adds to the stretch`() {
        assertEquals(35 * min, WatchRules.streakMs(streakMs = 34 * min, creditedMs = 1 * min, lastWatchAt = 0L, now = 0L))
    }

    // A drink of water must not hand out a fresh allowance.
    @Test
    fun `a short pause keeps the stretch`() {
        val last = 1_000_000L
        assertEquals(34 * min, WatchRules.streakMs(streakMs = 34 * min, creditedMs = 0L, lastWatchAt = last, now = last + WatchRules.BREAK_RESET_MS - 1))
    }

    @Test
    fun `a long pause starts the stretch over`() {
        val last = 1_000_000L
        assertEquals(0L, WatchRules.streakMs(streakMs = 34 * min, creditedMs = 0L, lastWatchAt = last, now = last + WatchRules.BREAK_RESET_MS))
    }

    @Test
    fun `a device that never watched has no stretch`() {
        assertEquals(0L, WatchRules.streakMs(streakMs = 0L, creditedMs = 0L, lastWatchAt = 0L, now = Long.MAX_VALUE / 2))
    }

    // ---- dueForRest: when the scheduled rest starts ----

    @Test
    fun `the rest starts once the stretch reaches the setting`() {
        assertTrue(WatchRules.dueForRest(enabled = true, sessionActive = false, streakMs = 30 * min, everyMinutes = 30))
        assertTrue(WatchRules.dueForRest(enabled = true, sessionActive = false, streakMs = 45 * min, everyMinutes = 30))
    }

    @Test
    fun `below the setting nothing starts`() {
        assertFalse(WatchRules.dueForRest(enabled = true, sessionActive = false, streakMs = 30 * min - 1, everyMinutes = 30))
    }

    @Test
    fun `a switched-off schedule never starts a rest`() {
        assertFalse(WatchRules.dueForRest(enabled = false, sessionActive = false, streakMs = 90 * min, everyMinutes = 30))
    }

    // A question or a rest is already up: a second rest on top of it would only fight the first.
    @Test
    fun `an open question or rest blocks a second rest`() {
        assertFalse(WatchRules.dueForRest(enabled = true, sessionActive = true, streakMs = 90 * min, everyMinutes = 30))
    }

    @Test
    fun `an out-of-range setting never fires`() {
        assertFalse(WatchRules.dueForRest(enabled = true, sessionActive = false, streakMs = 90 * min, everyMinutes = 0))
    }

    // ---- settings bounds ----

    @Test
    fun `every stays between five minutes and three hours`() {
        assertEquals(5, WatchRules.normalizeEvery(1))
        assertEquals(180, WatchRules.normalizeEvery(999))
        assertEquals(30, WatchRules.normalizeEvery(30))
    }

    @Test
    fun `length stays between one minute and one hour`() {
        assertEquals(1, WatchRules.normalizeLength(0))
        assertEquals(60, WatchRules.normalizeLength(240))
        assertEquals(10, WatchRules.normalizeLength(10))
    }

    // ---- bucketKey: where the time is filed ----

    @Test
    fun `time is filed under the app in front`() {
        assertEquals("com.xiaodianshi.tv.yst", WatchRules.bucketKey(appInFront = true, pkg = "com.xiaodianshi.tv.yst"))
    }

    @Test
    fun `time heard without a known app is filed under audio`() {
        assertEquals("audio", WatchRules.bucketKey(appInFront = false, pkg = "com.ktcp.video"))
        assertEquals("audio", WatchRules.bucketKey(appInFront = true, pkg = ""))
        assertEquals("audio", WatchRules.bucketKey(appInFront = true, pkg = null))
    }

    @Test
    fun `an absurdly long package name is cut to size`() {
        assertEquals(120, WatchRules.bucketKey(appInFront = true, pkg = "a".repeat(5_000)).length)
    }

    // ---- a whole afternoon, tick by tick ----

    /** A clock running the sampler's arithmetic: one state at a time, [WatchRules.TICK_MS] per sample. */
    private class Afternoon(startAt: Long = 1_700_000_000_000L) {
        var streak = 0L
        var lastWatchAt = 0L
        private var lastTick = 0L
        private var now = startAt

        /** Media plays for [ticks] samples. */
        fun watch(ticks: Int) = tick(ticks, watching = true)

        /** Nothing plays and nothing is in front for [ticks] samples. */
        fun idle(ticks: Int) = tick(ticks, watching = false)

        /** The screen goes off for [ms]: no samples run, and the gap is unknown when it comes back. */
        fun away(ms: Long) {
            now += ms
            streak = WatchRules.streakMs(streak, creditedMs = 0L, lastWatchAt = lastWatchAt, now = now)
            lastTick = 0L
        }

        private fun tick(ticks: Int, watching: Boolean) {
            for (i in 1..ticks) {
                now += WatchRules.TICK_MS
                val credit = WatchRules.creditedMs(lastTick, now, watching)
                streak = WatchRules.streakMs(streak, credit, lastWatchAt, now)
                lastTick = now
                if (credit > 0L) lastWatchAt = now
            }
        }
    }

    private fun due(streak: Long) = WatchRules.dueForRest(enabled = true, sessionActive = false, streakMs = streak, everyMinutes = 30)

    // 61 samples = 30 minutes of watching: the first sample only looks, the other 60 count.
    @Test
    fun `thirty minutes of ticking reaches the thirty minute rest`() {
        val a = Afternoon()
        a.watch(ticks = 60)
        assertEquals(29 * min + 30_000L, a.streak) // one sample short: not yet
        assertFalse(due(a.streak))
        a.watch(ticks = 1)
        assertEquals(30 * min, a.streak)
        assertTrue(due(a.streak))
    }

    // Watch 20 minutes, leave for 5, watch 10. The pause is short, so the stretch runs through it
    // and the rest is due after 30 minutes of screen time, not 30 minutes of clock time.
    @Test
    fun `a short break in the middle does not restart the count`() {
        val a = Afternoon()
        a.watch(ticks = 41)
        assertEquals(20 * min, a.streak)
        a.idle(ticks = 10)
        assertEquals(20 * min, a.streak)
        assertFalse(due(a.streak))
        a.watch(ticks = 20)
        assertEquals(30 * min, a.streak)
        assertTrue(due(a.streak))
    }

    // The same afternoon with an hour away: the stretch starts over and the rest is not due at 30.
    @Test
    fun `an hour away starts the count over`() {
        val a = Afternoon()
        a.watch(ticks = 41)
        a.away(60 * min)
        assertEquals(0L, a.streak)
        a.watch(ticks = 21) // the first sample after the screen came back only looks, the other 20 count
        assertEquals(10 * min, a.streak)
        assertFalse(due(a.streak))
    }

    // A paused player keeps the stretch alive for the five-minute grace, and no longer: ten minutes
    // after the last sample that counted, the stretch is gone even though the player never moved.
    @Test
    fun `a paused player counts for the grace and then stops`() {
        val now = 60 * min // an hour into the film, long past its window event
        assertTrue(WatchRules.foregroundCounts(hasApp = true, sinceEventMs = now, sinceSoundMs = 4 * min))
        assertFalse(WatchRules.foregroundCounts(hasApp = true, sinceEventMs = now, sinceSoundMs = 5 * min))
        val lastCounted = now
        assertEquals(60 * min, WatchRules.streakMs(60 * min, creditedMs = 0L, lastWatchAt = lastCounted, now = lastCounted + WatchRules.BREAK_RESET_MS - 1))
        assertEquals(0L, WatchRules.streakMs(60 * min, creditedMs = 0L, lastWatchAt = lastCounted, now = lastCounted + WatchRules.BREAK_RESET_MS))
    }
}
