package local.musicplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class RecommendTest {
    private fun song(id: String, by: String = "Singer $id", title: String = "Song $id", seconds: Long = 200) = Song(id, title, by, seconds, "art")
    private fun who(loved: List<Pair<Song, Double>>, known: Set<String> = loved.map { it.first.id }.toSet(), unwanted: Set<String> = emptySet(), just: Set<String> = emptySet(),
        habits: Map<String, Double> = emptyMap(), together: Map<String, Map<String, Double>> = emptyMap(), lately: List<String> = emptyList()) = Listening(loved, known, unwanted, just, habits, together, lately)

    private val a = song("a"); private val b = song("b")
    private val shared = song("shared")

    @Test fun `a song that goes with two favourites comes before one that goes with one`() {
        val links = mapOf("a" to listOf(song("x"), shared), "b" to listOf(song("y"), shared))
        assertEquals("shared", Recommend.discover(who(listOf(a to 5.0, b to 5.0)), links::get, random = Random(1)).first().id)
    }

    @Test fun `known, hidden and spoken things are not suggested as new`() {
        val links = mapOf("a" to listOf(b, song("hidden"), song("talk", title = "Podcast with a singer"), song("long", seconds = 3000), song("copy", title = "Song b (Remastered)"), song("good")))
        val found = Recommend.discover(who(listOf(a to 5.0, b to 1.0), unwanted = setOf("hidden")), links::get)
        assertEquals(listOf("good"), found.map { it.id })
    }

    @Test fun `one singer does not fill the start of a row`() {
        val links = mapOf("a" to (1..10).map { song("same$it", "Same") } + (1..5).map { song("other$it") })
        val found = Recommend.discover(who(listOf(a to 5.0)), links::get, random = Random(2)).take(6)
        assertTrue(found.map { it.channel }.toString(), found.count { it.channel == "Same" } <= 4)
    }

    @Test fun `quick picks mix familiar and new, without what was just played`() {
        val loved = (1..9).map { song("l$it") to 10.0 - it }
        val links = mapOf("l1" to (1..9).map { song("n$it") })
        val found = Recommend.quick(who(loved, just = setOf("l1")), links::get, 12)
        assertFalse(found.any { it.id == "l1" })
        assertEquals(4, found.count { it.id.startsWith("n") })
        assertEquals(12, found.size)
    }

    @Test fun `quick picks follow the songs played together and the time of the day`() {
        val loved = (1..8).map { song("l$it") to 5.0 }
        val found = Recommend.quick(who(loved, just = setOf("l1"), habits = mapOf("l7" to 3.0), together = mapOf("l1" to mapOf("l8" to 1.5)), lately = listOf("l1")), { null }, 8, Random(3))
        assertEquals(setOf("l7", "l8"), found.take(2).map { it.id }.toSet())
    }

    @Test fun `a mix keeps to its singer and what goes with them`() {
        val hers = song("h1", "Shreya Ghoshal, Someone")
        val links = mapOf("h1" to listOf(song("near")), "a" to listOf(song("far")))
        assertEquals(setOf("h1", "near"), Recommend.mix("shreya ghoshal", who(listOf(a to 9.0, hers to 3.0)), links::get).map { it.id }.toSet())
    }

    @Test fun `similar songs leave out the song itself and put known ones later`() {
        val links = mapOf("a" to listOf(a, b, song("x")))
        assertEquals(listOf("x", "b"), Recommend.like(a, who(listOf(a to 5.0, b to 5.0)), links::get, random = Random(4)).map { it.id })
    }

    @Test fun `forgotten favourites were played often and long ago`() {
        val day = 24 * 3600_000L
        val heard = listOf(Heard(song("old"), 5, 0, 100 * day), Heard(song("new"), 9, 0, 199 * day), Heard(song("once"), 1, 0, 100 * day), Heard(song("skipped"), 3, 6, 100 * day))
        assertEquals(listOf("old"), Recommend.forgotten(heard, emptySet(), 200 * day).map { it.id })
    }

    @Test fun `songs that play by themselves keep nearly the given order`() {
        val songs = (0 until 20).map { song("s$it") }
        val next = Recommend.next(songs, Listening(emptyList(), emptySet(), setOf("s0"), emptySet(), match = { if (it.id == "s19") 1.0 else 0.0 }))
        assertEquals("s1", next.first().id)
        assertEquals(19, next.size)
        assertTrue(next.indexOfFirst { it.id == "s19" } >= 14)
    }

    @Test fun `languages come in the order they are listened to`() {
        val order = Recommend.byListening(listOf("Telugu", "Hindi", "English"), listOf(listOf("Hindi") to 5.0, listOf("Telugu") to 2.0, emptyList<String>() to 9.0))
        assertEquals(listOf("Hindi", "Telugu", "English"), order)
        assertEquals(listOf("Telugu", "Hindi"), Recommend.byListening(listOf("Telugu", "Hindi"), emptyList()))
    }

    @Test fun `a blend takes from each list in turn and keeps one of each song`() {
        val blend = Recommend.blend(listOf(listOf(song("t1"), song("t2"), song("t3")), listOf(song("h1"), song("t2"))))
        assertEquals(listOf("t1", "h1", "t2", "t3"), blend.map { it.id })
    }

    @Test fun `a song in another language than the chosen ones is suggested after the rest`() {
        val links = mapOf("a" to listOf(song("other"), song("mine")))
        val listening = Listening(listOf(a to 5.0), setOf("a"), emptySet(), emptySet(), fits = { if (it.id == "other") 0.35 else 1.0 })
        assertEquals("mine", Recommend.discover(listening, links::get, random = Random(1)).first().id)
    }

    @Test fun `what goes with the song just heard comes first`() {
        val links = mapOf("a" to listOf(song("x")), "b" to listOf(song("y")))
        assertEquals("y", Recommend.discover(who(listOf(a to 5.0, b to 5.0), lately = listOf("b")), links::get, random = Random(1)).first().id)
    }

    @Test fun `songs played one after another belong together`() {
        val minute = 60_000L
        val found = Listening.pairs(listOf(Listen(0, a, 200, null), Listen(4 * minute, b, 200, null), Listen(90 * minute, shared, 200, null)))
        assertEquals(setOf("b"), found.getValue("a").keys)
        assertFalse("shared" in found)
    }

    @Test fun `nothing is suggested from nothing`() {
        assertTrue(Recommend.quick(who(emptyList()), { null }).isEmpty())
        assertTrue(Recommend.discover(who(emptyList()), { null }).isEmpty())
    }

    @Test fun `new singers come from songs near the favourites, without the ones already played`() {
        val links = mapOf("a" to listOf(song("x", "New One & Singer b"), song("hidden", "Unwanted")), "b" to listOf(song("y", "New One"), song("z", "Other")))
        val found = Recommend.artists(who(listOf(a to 5.0, b to 5.0), unwanted = setOf("hidden")), links::get, listOf("other"))
        assertEquals(listOf("New One"), found.map { it.first })
    }

    @Test fun `albums are ordered by how much their songs are loved, without singles`() {
        fun album(id: String, title: String) = Music.Listed(id, title, "", "", "")
        val c = song("c"); val d = song("d")
        val of = mapOf("a" to album("one", "Film"), "b" to album("two", "Other film"), "c" to album("two", "Other film"), "d" to album("three", "Song d (Single)"))
        assertEquals(listOf("two", "one"), Recommend.albums(listOf(a, b, c, d), of, mapOf("a" to 3.0, "b" to 2.0, "c" to 2.0, "d" to 9.0)).map { it.id })
    }
}
