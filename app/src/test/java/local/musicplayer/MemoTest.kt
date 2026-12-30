package local.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class MemoTest {
    @Test fun `an answer is worked out once, and the oldest are forgotten`() {
        var asked = 0
        val memo = Memo(2) { asked++; it.length }
        repeat(3) { assertEquals(3, memo["one"]) }
        assertEquals(1, asked)
        memo["three"]; memo["one"]; memo["seven"] // "three" was used the longest ago
        assertEquals(3, asked)
        memo["one"]; assertEquals(3, asked)
        memo["three"]; assertEquals(4, asked)
    }

    @Test fun `numbers and words are read from what a list holds`() {
        val song = songOf(mapOf("id" to "a", "title" to "T", "channel" to "C", "seconds" to "12.0", "queued" to true))!!
        assertEquals(Song("a", "T", "C", 12, "", true), song)
        assertEquals(null, songOf(mapOf("title" to "no id")))
    }
}
