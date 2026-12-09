package dev.plume

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagLogTest {

    @Test
    fun `line carries ts boot type and msg`() {
        val l = DiagLog.line(1700000000000L, 12345L, "crash", "boom")
        assertTrue(l.startsWith("{\"ts\":1700000000000"))
        assertTrue(l.contains("\"boot\":12345"))
        assertTrue(l.contains("\"type\":\"crash\""))
        assertTrue(l.contains("\"msg\":\"boom\""))
    }

    @Test
    fun `line without msg omits the field`() {
        assertFalse(DiagLog.line(1L, 0L, "app_start", "").contains("msg"))
    }

    @Test
    fun `line escapes quotes backslashes and newlines`() {
        val l = DiagLog.line(1L, 0L, "crash", "a\"b\\c\nd")
        assertTrue(l.contains("a\\\"b\\\\c\\nd"))
        assertFalse(l.contains('\n')) // the payload holds no raw newline
    }

    @Test
    fun `line appends kv pairs`() {
        val l = DiagLog.line(1L, 0L, "a11y_dead", "", mapOf("vendor" to "tcl"))
        assertTrue(l.contains("\"vendor\":\"tcl\""))
    }

    @Test
    fun `tsOf reads the leading timestamp`() {
        assertEquals(42L, DiagLog.tsOf("{\"ts\":42,\"boot\":0,\"type\":\"x\"}"))
    }

    @Test
    fun `tsOf rejects foreign lines`() {
        assertEquals(0L, DiagLog.tsOf("not json"))
        assertEquals(0L, DiagLog.tsOf("{\"boot\":1}"))
    }

    @Test
    fun `trimmed keeps everything under the cap`() {
        val lines = (1..10).map { "l$it" }
        assertEquals(lines, DiagLog.trimmed(lines, 2000, 1500))
    }

    @Test
    fun `trimmed keeps the newest tail when over the cap`() {
        val lines = (1..3000).map { "l$it" }
        val out = DiagLog.trimmed(lines, 2000, 1500)
        assertEquals(1500, out.size)
        assertEquals("l3000", out.last())
        assertEquals("l1501", out.first())
    }

    private fun line(ts: Long, type: String) = DiagLog.line(ts, 0L, type, "")

    // Konka V812 boots with a wall clock hours behind and syncs it about half a minute in. Every
    // line written before that carries an old timestamp and never passed the time window.
    @Test
    fun `everything after the last sent line is reported whatever its timestamp`() {
        val lines = listOf(line(1L, "app_start"), line(2L, "a11y_bound"), line(1_700_000_000_000L, "quiz_open"))
        assertEquals(
            listOf(line(2L, "a11y_bound"), line(1_700_000_000_000L, "quiz_open")),
            DiagLog.sinceLine(lines, lastSent = line(1L, "app_start"), sinceTs = 1_600_000_000_000L),
        )
    }

    @Test
    fun `nothing new means an empty list`() {
        val lines = listOf(line(1L, "app_start"), line(2L, "a11y_bound"))
        assertEquals(emptyList<String>(), DiagLog.sinceLine(lines, lastSent = line(2L, "a11y_bound"), sinceTs = 0L))
    }

    // The log is trimmed from the top, so the remembered line can be gone: fall back to the time window.
    @Test
    fun `a forgotten line falls back to the time window`() {
        val lines = listOf(line(1_700_000_000_000L, "quiz_open"), line(1_700_000_100_000L, "quiz_done"))
        assertEquals(
            listOf(line(1_700_000_100_000L, "quiz_done")),
            DiagLog.sinceLine(lines, lastSent = line(1L, "app_start"), sinceTs = 1_700_000_050_000L),
        )
    }

    @Test
    fun `a first report uses the time window`() {
        val lines = listOf(line(10L, "app_start"), line(20L, "quiz_open"))
        assertEquals(listOf(line(20L, "quiz_open")), DiagLog.sinceLine(lines, lastSent = null, sinceTs = 15L))
    }

    @Test
    fun `only the newest lines go out when a flood built up`() {
        val lines = (1..600).map { line(it.toLong(), "e$it") }
        val out = DiagLog.sinceLine(lines, lastSent = null, sinceTs = 0L, limit = 500)
        assertEquals(500, out.size)
        assertEquals(line(600L, "e600"), out.last())
    }
}
