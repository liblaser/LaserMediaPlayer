package io.github.pierrebog.lasermediaplayer.disc

import io.github.pierrebog.lasermediaplayer.testing.FakeWeb
import io.github.pierrebog.lasermediaplayer.testing.minutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Which of TMDB's answers is taken for a disc, and what is read of it. */
class TmdbTest {

    @Before
    fun setUp() = FakeWeb.reset()

    private fun films(vararg films: Pair<String, Int>) {
        FakeWeb.answer("/search/movie", """{"results":[${films.withIndex().joinToString(",") { (i, f) ->
            """{"id":${i + 1},"title":"${f.first}","original_title":"${f.first}","release_date":"2000-05-04",
                "poster_path":"/p${i + 1}.jpg","original_language":"en"}"""
        }}]}""")
        films.forEachIndexed { i, f -> FakeWeb.answer("/movie/${i + 1}?", """{"runtime":${f.second}}""") }
    }

    private fun find(query: String, vararg lengths: Int, partial: Boolean = false) =
        Tmdb.find(query, lengths.map(::minutes), "en", "KEY", partial)

    @Test
    fun filmOfTheDiscsLength() {
        films("Gladiator" to 155)
        val match = find("GLADIATOR", 154)!!
        assertEquals("Gladiator", match.title)
        assertEquals("2000", match.year)
        assertEquals("https://image.tmdb.org/t/p/w500/p1.jpg", match.posterUrl)
        assertEquals("en", match.originalLanguage)
        assertEquals(minutes(155), match.runtimeMs)
        assertTrue(match.named)
    }

    @Test
    fun noFilmOfAnotherLength() {
        films("Gladiator" to 155)
        assertNull(find("GLADIATOR", 90))
    }

    @Test
    fun theFilmNamedSoComesBeforeACloserOne() {
        films("Rio Corgo" to 92, "Rio" to 96)
        assertEquals("Rio", find("RIO", 92)?.title)
    }

    @Test
    fun palDiscsPlayFaster() {
        films("Vaiana" to 107, "Vaiana 2" to 100)
        assertEquals("Vaiana", find("VAIANA", 103)?.title)
        /* 107 minutes at 24 frames a second are 102:43 at 25. */
        assertEquals(16_800L, Tmdb.gap(minutes(107), minutes(103)))
        assertNull(Tmdb.gap(minutes(107), minutes(90)))
    }

    @Test
    fun anyOfTheDiscsVersionsMayFit() {
        films("Terminator 2" to 137)
        assertNull(find("TERMINATOR 2", 156))
        assertEquals("Terminator 2", find("TERMINATOR 2", 156, 137)?.title)
    }

    @Test
    fun aSideHoldsAPartOfTheFilm() {
        films("Gladiator" to 155)
        assertNull(find("GLADIATOR", 80))
        assertEquals("Gladiator", find("GLADIATOR", 80, partial = true)?.title)
    }

    @Test
    fun withoutALengthTheNameDecides() {
        films("The Lord of the Rings: The Fellowship of the Ring" to 178)
        assertNotNull(find("FELLOWSHIP OF THE RING"))
        assertNull(find("GLADIATOR"))
    }

    @Test
    fun accentsAreIgnored() {
        films("Le Fabuleux Destin d'Amélie Poulain" to 122)
        assertNotNull(find("AMELIE POULAIN"))
    }

    @Test
    fun whatTmdbDoesNotKnowIsNotShownAsNull() {
        FakeWeb.answer("/search/movie", """{"results":[{"id":1,"title":null,"original_title":"Gladiator",
            "release_date":null,"poster_path":null,"original_language":null}]}""")
        val match = find("GLADIATOR")!!
        assertEquals("Gladiator", match.title)
        assertNull(match.year)
        assertNull(match.posterUrl)
        assertNull(match.originalLanguage)
    }

    @Test
    fun seasonWithoutADate() {
        FakeWeb.answer("/search/tv", """{"results":[{"id":7,"name":"Friends","first_air_date":"1994-09-22"}]}""")
        FakeWeb.answer("/tv/7/season/1?", """{"name":"Season 1","air_date":null,"poster_path":null}""")
        val match = Tmdb.findShow("FRIENDS", 1, "en", "KEY")!!
        assertEquals("Friends – Season 1", match.title)
        assertEquals("1994", match.year)
        assertTrue(match.series)
    }

    @Test
    fun episodesAreNamedAfterTheDiscsNumber() {
        FakeWeb.answer("/search/tv", """{"results":[{"id":7,"name":"Friends"}]}""")
        FakeWeb.answer("/tv/7/season/1?", """{"name":"Season 1","episodes":[${(1..6).joinToString(",") {
            """{"episode_number":$it,"name":${if (it == 4) "null" else "\"Episode $it\""},"runtime":25}"""
        }}]}""")
        val match = Tmdb.findShow("FRIENDS", 1, "en", "KEY",
                                  listOf(EpisodeInfo(2, minutes(25)), EpisodeInfo(3, minutes(24))),
                                  discNumber = 2)!!
        /* The third and the fourth, the latter without a name. */
        assertEquals(mapOf(2 to EpisodeName(3, "Episode 3"), 3 to EpisodeName(4, "")), match.episodes)
    }

    @Test
    fun aSeriesOfAnotherNameIsNoMatch() {
        FakeWeb.answer("/search/tv", """{"results":[{"id":7,"name":"Friends"}]}""")
        assertNull(Tmdb.findShow("GLADIATOR", null, "en", "KEY"))
    }

    @Test
    fun episodesPlacedInTheirSeason() {
        fun align(lengths: List<Int>, runtimes: List<Int>, disc: Int? = null) =
            Tmdb.alignEpisodes(lengths.map(::minutes), runtimes.map(::minutes), disc)

        assertEquals(0, align(listOf(50, 50), listOf(50, 50)))
        /* Only one place fits. */
        assertEquals(1, align(listOf(70, 50), listOf(50, 70, 50)))
        /* Several do: the disc's number tells, else nothing. */
        assertEquals(2, align(listOf(50, 50), listOf(50, 50, 50, 50), disc = 2))
        assertNull(align(listOf(50, 50), listOf(50, 50, 50, 50)))
        assertNull(align(listOf(50, 50), listOf(50)))
        assertNull(align(emptyList(), listOf(50)))
    }

    @Test
    fun keyChecked() {
        FakeWeb.answer("api_key=GOOD", "{}")
        FakeWeb.answer("api_key=BAD", "{}", code = 401)
        FakeWeb.answer("api_key=BUSY", "{}", code = 500)
        assertEquals(true, Tmdb.check("GOOD"))
        assertEquals(false, Tmdb.check("BAD"))
        assertNull(Tmdb.check("BUSY"))
        assertNull(Tmdb.check("OFFLINE"))
    }

    @Test
    fun theKeyIsNotInTheErrors() {
        FakeWeb.answer("/search/movie", "{}", code = 500)
        val error = assertThrows(Exception::class.java) { find("GLADIATOR", 155) }
        assertFalse(error.toString().contains("KEY"))
    }
}
