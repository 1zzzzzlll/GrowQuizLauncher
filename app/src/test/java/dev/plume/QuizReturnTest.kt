package dev.plume

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rule that decides whether a finished quiz hands a player back. */
class QuizReturnTest {

    private val hour = 3_600_000L

    @Test
    fun `the app in front when the quiz opened is handed back`() {
        assertEquals(
            "com.ktcp.video",
            QuizReturn.pick("com.ktcp.video", appAt = 1_000_000, desktopAt = 900_000, now = 1_060_000, maxAgeMs = 6 * hour),
        )
    }

    @Test
    fun `a quiz that opened over the desktop hands nothing back`() {
        assertNull(QuizReturn.pick("com.ktcp.video", appAt = 900_000, desktopAt = 1_000_000, now = 1_060_000, maxAgeMs = 6 * hour))
    }

    @Test
    fun `the same second counts as the desktop`() {
        assertNull(QuizReturn.pick("com.ktcp.video", appAt = 1_000_000, desktopAt = 1_000_000, now = 1_060_000, maxAgeMs = 6 * hour))
    }

    @Test
    fun `a player left behind hours ago is not the interrupted one`() {
        assertNull(QuizReturn.pick("com.ktcp.video", appAt = 1_000_000, desktopAt = 0, now = 1_000_000 + 7 * hour, maxAgeMs = 6 * hour))
    }

    @Test
    fun `nothing recorded means nothing to hand back`() {
        assertNull(QuizReturn.pick(null, appAt = 0, desktopAt = 0, now = 1_000_000, maxAgeMs = 6 * hour))
        assertNull(QuizReturn.pick("", appAt = 0, desktopAt = 0, now = 1_000_000, maxAgeMs = 6 * hour))
    }

    // A clock that ran backwards (a power cut, a manual change) must not turn a record into a target.
    @Test
    fun `a record from the future is ignored`() {
        assertNull(QuizReturn.pick("com.ktcp.video", appAt = 2_000_000, desktopAt = 0, now = 1_000_000, maxAgeMs = 6 * hour))
    }

    @Test
    fun `monotonic boot-aware pick discards records from an earlier boot`() {
        // Same boot: works normally even at low uptime right after boot.
        assertEquals(
            "com.xiaodianshi.tv.yst",
            QuizReturn.pick("com.xiaodianshi.tv.yst", appAt = 20_000, appBoot = 5, desktopAt = 10_000, desktopBoot = 5, now = 40_000, currentBoot = 5, maxAgeMs = 6 * hour),
        )
        // App recorded in boot 4 must be ignored in boot 5 even though elapsedRealtime is small.
        assertNull(
            QuizReturn.pick("com.xiaodianshi.tv.yst", appAt = 20_000, appBoot = 4, desktopAt = 0, desktopBoot = 5, now = 40_000, currentBoot = 5, maxAgeMs = 6 * hour),
        )
        // Desktop timestamp from an earlier boot must not block a fresh app from the current boot.
        assertEquals(
            "com.xiaodianshi.tv.yst",
            QuizReturn.pick("com.xiaodianshi.tv.yst", appAt = 20_000, appBoot = 5, desktopAt = 999_000, desktopBoot = 4, now = 40_000, currentBoot = 5, maxAgeMs = 6 * hour),
        )
    }

    @Test
    fun `the video goes back after a finished quiz but never over a newer question or rest`() {
        assertTrue(QuizReturn.shouldHandBack(fromQuiz = true, sessionOpen = false))
        // The "just finished" mark outlives the desktop's next resume when a rest opens first.
        assertFalse(QuizReturn.shouldHandBack(fromQuiz = true, sessionOpen = true))
        assertFalse(QuizReturn.shouldHandBack(fromQuiz = false, sessionOpen = false))
    }

    @Test
    fun `ime, tv settings, ad overlays, launchers, and non-launchables never overwrite real players`() {
        val self = "dev.plume.growquiz"
        val imes = setOf("com.baidu.input_tv")
        assertTrue(QuizReturn.isTrackablePackage("com.fongmi.android.tv", self, imes))
        assertFalse(QuizReturn.isTrackablePackage("com.sohu.inputmethod.sogou.tv", self, imes))
        assertFalse(QuizReturn.isTrackablePackage("com.baidu.input_tv", self, imes))
        assertFalse(QuizReturn.isTrackablePackage("com.android.tv.settings", self, imes))
        assertFalse(QuizReturn.isTrackablePackage("com.huawei.homevision.settings", self, imes))
        assertFalse(QuizReturn.isTrackablePackage("com.konka.systemadvert", self, imes))
        assertFalse(QuizReturn.isTrackablePackage(self, self, imes))
        assertFalse(QuizReturn.isTrackablePackage("com.some.overlay", self, imes, hasLaunchIntent = false))
        assertFalse(QuizReturn.isTrackablePackage("com.mitv.tvhome", self, imes, isHome = true))
        assertFalse(QuizReturn.isTrackablePackage("com.blocked.game", self, imes, isBlocked = true))
    }
}
