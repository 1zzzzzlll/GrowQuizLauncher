package dev.plume.quiz

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RestReclaimTest {

    // The page's own watchdog brings a covered page back within a second. The reclaim waits, so a
    // page that is alive only hands over when that watchdog has had its chance and failed.
    @Test
    fun `a page that just left is given its grace`() {
        val r = RestReclaim()
        assertNull(r.tick(now = 10_000, missing = true))
        assertNull(r.tick(now = 11_999, missing = true))
        assertEquals(2_000L, r.tick(now = 12_000, missing = true))
    }

    @Test
    fun `a second attempt waits for the first gap`() {
        val r = RestReclaim()
        r.tick(now = 10_000, missing = true)
        r.tick(now = 12_000, missing = true)
        assertNull(r.tick(now = 12_001, missing = true))
        assertNull(r.tick(now = 16_999, missing = true))
        assertEquals(7_000L, r.tick(now = 17_000, missing = true))
    }

    // A TV whose launcher keeps closing the page must not get a start every second.
    @Test
    fun `attempts back off and stop growing at the cap`() {
        val r = RestReclaim()
        r.tick(now = 10_000, missing = true)
        var now = 12_000L
        val waits = ArrayList<Long>()
        repeat(6) {
            r.tick(now, missing = true)
            var next = now + 1
            while (r.tick(next, missing = true) == null) next++
            waits += next - now
            now = next
        }
        assertEquals(listOf(5_000L, 10_000L, 20_000L, 40_000L, 60_000L, 60_000L), waits)
    }

    @Test
    fun `a page back in front starts the next episode from the grace`() {
        val r = RestReclaim()
        r.tick(now = 10_000, missing = true)
        r.tick(now = 12_000, missing = true)
        assertNull(r.tick(now = 13_000, missing = false))
        assertNull(r.tick(now = 20_000, missing = true))
        assertNull(r.tick(now = 21_999, missing = true))
        assertEquals(2_000L, r.tick(now = 22_000, missing = true))
    }

    // The rest ended, or the screen went dark: whatever was owed is not owed now.
    @Test
    fun `a rest that is over or a dark screen starts over too`() {
        val r = RestReclaim()
        r.tick(now = 10_000, missing = true)
        r.tick(now = 12_000, missing = true)
        assertNull(r.tick(now = 13_000, missing = false))
        assertNull(r.tick(now = 14_000, missing = false))
    }

    @Test
    fun `nothing is due while the page is in front`() {
        val r = RestReclaim()
        assertNull(r.tick(now = 10_000, missing = false))
        assertNull(r.tick(now = 100_000, missing = false))
    }
}
