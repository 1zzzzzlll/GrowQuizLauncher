package dev.plume

import dev.plume.EnvCheck.Key
import dev.plume.EnvCheck.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnvCheckTest {

    private fun items(
        sdk: Int = 34,
        form: String = DeviceForm.TV,
        overlay: Boolean = true,
        exactAlarm: Boolean = true,
        batteryFree: Boolean = true,
        notifications: Boolean = true,
        fullScreen: Boolean = true,
        a11yEnabled: Boolean = true,
        a11yBound: Boolean = true,
        snapBack: Boolean = true,
        snapOkCount: Int = 3,
        tts: String = "available",
        ttsWanted: Boolean = true,
        pack: String = "",
    ) = EnvCheck.items(
        sdk, form, overlay, exactAlarm, batteryFree, notifications, fullScreen,
        a11yEnabled, a11yBound, snapBack, snapOkCount, tts, ttsWanted, pack,
    )

    @Test fun everythingGrantedPasses() {
        val list = items()
        assertEquals(8, list.size)
        assertTrue(list.all { it.state == State.PASS })
        assertEquals(0, EnvCheck.openCount(list))
        assertTrue(list.all { it.fix.isEmpty() })
    }

    @Test fun aPlatformTooOldNeverShowsWhatItCannotGrant() {
        val keys = items(sdk = 30).map { it.key }
        assertFalse(Key.EXACT_ALARM in keys)
        assertFalse(Key.NOTIFICATION in keys)
        assertFalse(Key.FULL_SCREEN in keys)
        assertEquals(listOf(Key.OVERLAY, Key.BATTERY, Key.HOME_SERVICE, Key.SNAP_BACK, Key.TTS), keys)
    }

    @Test fun aFailedCheckOnATvLeadsWithTheCommand() {
        val list = items(overlay = false)
        val overlay = list.first { it.key == Key.OVERLAY }
        assertEquals(State.FAIL, overlay.state)
        assertTrue(overlay.fix.isNotEmpty())
        assertEquals(listOf("adb shell appops set dev.plume.growquiz SYSTEM_ALERT_WINDOW allow"), overlay.adb)
        // Snap-back cannot work without the overlay grant, so it fails along with it.
        assertEquals(State.FAIL, list.first { it.key == Key.SNAP_BACK }.state)
        assertEquals(2, EnvCheck.openCount(list))
    }

    @Test fun aPhoneGetsTheSettingsPathInsteadOfCommands() {
        val list = items(form = DeviceForm.PHONE, overlay = false, batteryFree = false, a11yEnabled = false, a11yBound = false)
        // Every one of these has a settings page on a phone, so no row sends the parent to a computer.
        assertTrue(list.filter { it.state == State.FAIL }.all { it.adb.isEmpty() })
        assertTrue(list.first { it.key == Key.OVERLAY }.fix.contains("设置"))
        // A tablet reads the same way; an unknown form stays on the TV path, which never needs a page.
        assertTrue(items(form = DeviceForm.TABLET, overlay = false).first { it.key == Key.OVERLAY }.adb.isEmpty())
        assertTrue(items(form = DeviceForm.UNKNOWN, overlay = false).first { it.key == Key.OVERLAY }.adb.isNotEmpty())
    }

    @Test fun theHomeServiceHasThreeStates() {
        assertEquals(State.FAIL, items(a11yEnabled = false, a11yBound = false).first { it.key == Key.HOME_SERVICE }.state)
        assertEquals(State.WARN, items(a11yEnabled = true, a11yBound = false).first { it.key == Key.HOME_SERVICE }.state)
        assertEquals(State.PASS, items(a11yEnabled = true, a11yBound = true).first { it.key == Key.HOME_SERVICE }.state)
        // Only the un-enabled state sends the parent to a computer.
        assertEquals(2, items(a11yEnabled = false, a11yBound = false).first { it.key == Key.HOME_SERVICE }.adb.size)
    }

    @Test fun snapBackWaitsForEvidence() {
        assertEquals(State.WARN, items(snapOkCount = 0).first { it.key == Key.SNAP_BACK }.state)
        assertEquals(State.FAIL, items(snapBack = false).first { it.key == Key.SNAP_BACK }.state)
    }

    @Test fun speechLeavesTheListWhenReadAloudIsOff() {
        assertFalse(Key.TTS in items(ttsWanted = false).map { it.key })
        assertEquals(State.WARN, items(tts = "initializing").first { it.key == Key.TTS }.state)
        assertEquals(State.FAIL, items(tts = "no-engine").first { it.key == Key.TTS }.state)
    }

    @Test fun theBundledVoiceCountsAsSpeech() {
        val row = items(tts = "embedded").first { it.key == Key.TTS }
        assertEquals(State.PASS, row.state)
        assertEquals("内置语音", row.detail)
        val cloudRow = items(tts = "cloud").first { it.key == Key.TTS }
        assertEquals(State.PASS, cloudRow.state)
        assertEquals("云端语音", cloudRow.detail)
    }

    @Test fun aMissingVoicePointsAtTheDownloadInsteadOfAdb() {
        val row = items(tts = "no-engine", pack = "").first { it.key == Key.TTS }
        assertEquals(State.FAIL, row.state)
        assertTrue(row.fix.contains("内置语音"))
        assertTrue(row.adb.isEmpty()) // loaded in the app: no computer, no settings page
        // A pack that is downloading is not a failure the parent must fix.
        assertEquals(State.WARN, items(tts = "no-engine", pack = "downloading:42").first { it.key == Key.TTS }.state)
        assertEquals(State.WARN, items(tts = "no-engine", pack = "unpacking").first { it.key == Key.TTS }.state)
    }

    @Test fun aFailedDownloadSaysItCanBeResumed() {
        val row = items(tts = "no-engine", pack = "failed").first { it.key == Key.TTS }
        assertEquals(State.FAIL, row.state)
        assertTrue(row.fix.contains("接着上次"))
        // A working engine keeps the row green even while an unused pack sits on disk.
        assertEquals(State.PASS, items(tts = "available", pack = "ready").first { it.key == Key.TTS }.state)
    }

    @Test fun silentPopupBlockEscalatesMissingOverlayHint() {
        val row = EnvCheck.items(
            sdk = 30, form = DeviceForm.TV, overlay = false, exactAlarm = true, batteryFree = true,
            notifications = true, fullScreen = true, a11yEnabled = false, a11yBound = false,
            snapBack = true, snapOkCount = 0, tts = "embedded", ttsWanted = true, popupBlocked = true,
        ).first { it.key == Key.OVERLAY }
        assertEquals(State.FAIL, row.state)
        assertTrue(row.fix.contains("已检测到定时弹题被系统拦截"))
    }

    @Test fun exactAlarmAdbCommandUsesAppops() {
        val row = items(sdk = 34, exactAlarm = false).first { it.key == Key.EXACT_ALARM }
        assertEquals(State.FAIL, row.state)
        assertEquals(listOf("adb shell appops set dev.plume.growquiz SCHEDULE_EXACT_ALARM allow"), row.adb)
    }

    @Test fun backgroundKillDetectionAddsKeepAliveCommandsAndBrandGuide() {
        val tvRow = EnvCheck.items(
            sdk = 28, form = DeviceForm.TV, overlay = true, exactAlarm = true, batteryFree = true,
            notifications = true, fullScreen = true, a11yEnabled = false, a11yBound = false,
            snapBack = true, snapOkCount = 0, tts = "embedded", ttsWanted = true,
            vendor = Vendor.SKYWORTH, frequentBgKills = true,
        ).first { it.key == Key.BATTERY }
        assertEquals(State.FAIL, tvRow.state)
        assertEquals("频繁被后台强杀", tvRow.detail)
        assertTrue(tvRow.fix.contains("创维"))
        assertTrue(tvRow.adb.any { it.contains("RUN_IN_BACKGROUND") })
        assertTrue(tvRow.adb.any { it.contains("set-standby-bucket") })

        val restrictedPhone = EnvCheck.items(
            sdk = 34, form = DeviceForm.PHONE, overlay = true, exactAlarm = true, batteryFree = true,
            notifications = true, fullScreen = true, a11yEnabled = true, a11yBound = true,
            snapBack = true, snapOkCount = 1, tts = "cloud", ttsWanted = true,
            vendor = Vendor.HUAWEI, bgRestricted = true,
        ).first { it.key == Key.BATTERY }
        assertEquals(State.FAIL, restrictedPhone.state)
        assertEquals("后台受限制", restrictedPhone.detail)
        assertTrue(restrictedPhone.adb.isEmpty())
        assertTrue(restrictedPhone.fix.contains("华为"))
    }

    @Test fun cloudVoiceWithoutOfflineBackupWarnsAndOlderAgeNotesNoAutoRead() {
        val warn = EnvCheck.items(
            sdk = 30, form = DeviceForm.TV, overlay = true, exactAlarm = true, batteryFree = true,
            notifications = true, fullScreen = true, a11yEnabled = true, a11yBound = true,
            snapBack = true, snapOkCount = 1, tts = "cloud", ttsWanted = true,
            offlineVoiceReady = false,
        ).first { it.key == Key.TTS }
        assertEquals(State.WARN, warn.state)
        assertTrue(warn.detail.contains("缺离线兜底"))

        val older = EnvCheck.items(
            sdk = 30, form = DeviceForm.TV, overlay = true, exactAlarm = true, batteryFree = true,
            notifications = true, fullScreen = true, a11yEnabled = true, a11yBound = true,
            snapBack = true, snapOkCount = 1, tts = "cloud", ttsWanted = true,
            offlineVoiceReady = true, age = 12,
        ).first { it.key == Key.TTS }
        assertEquals(State.PASS, older.state)
        assertTrue(older.detail.contains("12岁不自动朗读"))
    }

    @Test fun vendorAdbGuidesCoverMajorBrands() {
        assertTrue(EnvCheck.vendorAdbGuide(Vendor.SKYWORTH).contains("上上下下左右左右"))
        assertTrue(EnvCheck.vendorAdbGuide(Vendor.TCL).contains("上、下、左、右"))
        assertTrue(EnvCheck.vendorAdbGuide(Vendor.HUAWEI).contains("USB 调试"))
        assertTrue(EnvCheck.vendorAdbGuide(Vendor.OTHER).contains("版本号"))
    }
}
