package dev.plume

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BgHealthTest {

    @Test
    fun detectsFrequentBackgroundKillsWithoutAlarms() {
        // Skyworth 9TA23_A20P signature: many restarts in one boot, zero background alarms fired.
        assertTrue(BgHealth.isFrequentKill(quizEnabled = true, bootStarts = 4, alarmsInBoot = 0, rapidRestarts = 0))
        assertTrue(BgHealth.isFrequentKill(quizEnabled = true, bootStarts = 3, alarmsInBoot = 5, rapidRestarts = 2))
        // Disabled quiz must never alarm the parent about background kills.
        assertFalse(BgHealth.isFrequentKill(quizEnabled = false, bootStarts = 20, alarmsInBoot = 0, rapidRestarts = 10))
        // Healthy devices with alarms firing or only occasional restarts stay green.
        assertFalse(BgHealth.isFrequentKill(quizEnabled = true, bootStarts = 5, alarmsInBoot = 3, rapidRestarts = 1))
        assertFalse(BgHealth.isFrequentKill(quizEnabled = true, bootStarts = 2, alarmsInBoot = 0, rapidRestarts = 1))
    }

    @Test
    fun mapsExitReasonCodesToReadableNames() {
        assertEquals("LOW_MEMORY", BgHealth.exitReasonName(3))
        assertEquals("CRASH", BgHealth.exitReasonName(4))
        assertEquals("USER_REQUESTED", BgHealth.exitReasonName(10))
        assertEquals("FREEZER", BgHealth.exitReasonName(14))
        assertEquals("UNKNOWN(99)", BgHealth.exitReasonName(99))
    }
}
