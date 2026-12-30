package local.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadsTest {
    private val twenty = (1..20).map { "$it" }

    @Test fun `five of twenty start and the rest wait`() {
        val running = mutableSetOf<String>()
        while (true) running += nextDownload(twenty, running, emptySet(), 5) ?: break
        assertEquals(setOf("1", "2", "3", "4", "5"), running)
        running -= "2"
        assertEquals("6", nextDownload(twenty - "2", running, emptySet(), 5))
    }

    @Test fun `a song that failed does not hold up the others`() {
        assertEquals("2", nextDownload(twenty, emptySet(), setOf("1"), 5))
        assertNull(nextDownload(listOf("1"), emptySet(), setOf("1"), 5))
    }

    @Test fun `dragging selects all songs in between, and gives back the ones the finger left again`() {
        val ids = listOf("a", "b", "c", "d", "e")
        assertEquals(setOf("e", "b", "c", "d"), picked(setOf("e"), ids, 1, 3, true))
        assertEquals(setOf("e", "b"), picked(setOf("e"), ids, 1, 1, true))
        assertEquals(setOf("a", "b"), picked(setOf("b"), ids, 1, 0, true))
        assertEquals(setOf("a", "e"), picked(ids.toSet(), ids, 3, 1, false))
    }

    @Test fun `speed is measured over the last seconds and gives the time left`() {
        val speed = Speed()
        assertEquals(0, speed.now)
        speed.add(0, 0)
        assertEquals(0, speed.now)
        for (second in 1..20) speed.add(second * 1000L, second * 2_000_000L)
        assertEquals(2_000_000, speed.now)
        for (second in 21..40) speed.add(second * 1000L, 40_000_000L)
        assertEquals(0, speed.now)
        assertEquals("2.0 MB/s", speedWords(2_000_000))
        assertEquals("350 KB/s", speedWords(350_400))
        assertEquals("6 s left", timeLeft(10_000_000, 2_000_000))
        assertEquals("2 min left", timeLeft(200_000_000, 2_000_000))
        assertEquals("1 h 6 min left", timeLeft(8_000_000_000, 2_000_000))
        assertNull(timeLeft(10_000_000, 0))
    }

    @Test fun `the phone's storage is given in whole percent`() {
        assertEquals(75, percentUsed(128, 32))
        assertEquals(0, percentUsed(0, 0))
        assertEquals(100, percentUsed(100, 0))
    }
}
