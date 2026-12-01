package dev.plume

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashReportRulesTest {

    @Test
    fun crashDialogAndUploadTrackIndependently() {
        val crashAt = 10_000L
        assertTrue(CrashLog.shouldShow(crashAt, shownAt = 0L))
        assertFalse(CrashLog.shouldShow(crashAt, shownAt = crashAt))
        // Dismissing the TV dialog does not suppress uploading the full stack trace.
        assertTrue(CrashLog.shouldUpload(crashAt, uploadedAt = 0L))
        assertFalse(CrashLog.shouldUpload(crashAt, uploadedAt = crashAt))
        // A newer crash resets both.
        assertTrue(CrashLog.shouldShow(crashAt + 1L, shownAt = crashAt))
        assertTrue(CrashLog.shouldUpload(crashAt + 1L, uploadedAt = crashAt))
    }

    @Test
    fun unuploadedCrashBypassesTwelveHourThrottleAndFailedUploadsRetrySooner() {
        val now = 20L * 3_600_000L
        // Routine upload within 12 h is throttled.
        assertFalse(
            ReportUpload.shouldAttemptUpload(
                now = now,
                lastAttemptAt = now - 60 * 60_000L,
                lastOk = true,
                hasUnuploadedCrash = false,
            ),
        )
        // Un-uploaded crash uploads after the 5-minute retry floor.
        assertTrue(
            ReportUpload.shouldAttemptUpload(
                now = now,
                lastAttemptAt = now - ReportUpload.CRASH_RETRY_MS,
                lastOk = true,
                hasUnuploadedCrash = true,
            ),
        )
        assertFalse(
            ReportUpload.shouldAttemptUpload(
                now = now,
                lastAttemptAt = now - ReportUpload.CRASH_RETRY_MS + 1L,
                lastOk = true,
                hasUnuploadedCrash = true,
            ),
        )
        // Failed routine upload retries after 30 minutes instead of waiting 12 hours.
        assertFalse(
            ReportUpload.shouldAttemptUpload(
                now = now,
                lastAttemptAt = now - ReportUpload.FAIL_RETRY_MS + 1L,
                lastOk = false,
                hasUnuploadedCrash = false,
            ),
        )
        assertTrue(
            ReportUpload.shouldAttemptUpload(
                now = now,
                lastAttemptAt = now - ReportUpload.FAIL_RETRY_MS,
                lastOk = false,
                hasUnuploadedCrash = false,
            ),
        )
    }
}
