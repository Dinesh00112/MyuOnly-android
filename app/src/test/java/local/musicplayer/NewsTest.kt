package local.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class NewsTest {
    private val all = listOf(Version(25, "1.24", "a"), Version(26, "1.25", "b"), Version(27, "1.26", "c"))
    private fun codes(told: Long, installed: Long) = untold(all, told, installed).map { it.code }

    @Test fun `only versions since the last time are told, the newest first`() {
        assertEquals(listOf(26L, 25L), codes(24, 26))
        assertEquals(listOf(26L), codes(25, 26))
        assertEquals(emptyList<Long>(), codes(26, 26))
    }
}
