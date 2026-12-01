package dev.plume

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherAppsTest {
    @Test fun tvEntriesTakePrecedenceAndPhoneOnlyAppsRemain() {
        val tv = listOf("both" to "tv", "tv-only" to "tv")
        val other = listOf("both" to "phone", "phone-only" to "phone")
        assertEquals(tv + ("phone-only" to "phone"), preferTvApps(tv, other) { it.first })
    }

    @Test fun permissionProtectedAndUnexportedLauncherActivitiesAreFilteredOut() {
        // Normal third-party app: exported, no permission gate.
        assertTrue(isLaunchableActivity(exported = true, permission = null) { false })
        assertTrue(isLaunchableActivity(exported = true, permission = "") { false })
        // Xiaomi MiTV com.mitv.tvhome/.MainActivityUserMode requires signature permission HOME_STATE.
        assertFalse(
            isLaunchableActivity(
                exported = true,
                permission = "com.mitv.tvhome.permission.HOME_STATE",
            ) { false },
        )
        // Allowed when we do hold the required permission.
        assertTrue(
            isLaunchableActivity(
                exported = true,
                permission = "android.permission.INTERNET",
            ) { it == "android.permission.INTERNET" },
        )
        // Non-exported activity is never launchable.
        assertFalse(isLaunchableActivity(exported = false, permission = null) { true })
    }
}
