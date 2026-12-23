package io.github.pierrebog.lasermediaplayer.disc

import io.github.pierrebog.lasermediaplayer.settings.AppSettings
import io.github.pierrebog.lasermediaplayer.testing.FakeContext
import io.github.pierrebog.lasermediaplayer.testing.FakeWeb
import io.github.pierrebog.lasermediaplayer.testing.disc
import io.github.pierrebog.lasermediaplayer.testing.minutes
import io.github.pierrebog.lasermediaplayer.testing.setInterfaceLanguage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A film or a series looked up, and what is kept of it. */
class FilmLookupTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var settings: AppSettings
    private lateinit var lookup: FilmLookup

    @Before
    fun setUp() {
        FakeWeb.reset()
        setInterfaceLanguage("en")
        val context = FakeContext(folder.root)
        context.getSharedPreferences("settings", 0).edit().putString("tmdb_key", "KEY").apply()
        settings = AppSettings(context)
        lookup = FilmLookup(context, settings)
    }

    private val gladiator = disc("GLADIATOR").copy(discId = "id1", mainLengthMs = minutes(155))

    private fun answerGladiator() {
        FakeWeb.answer("/search/movie", """{"results":[{"id":1,"title":"Gladiator",
            "release_date":"2000-05-04","poster_path":"/p.jpg","original_language":"en"}]}""")
        FakeWeb.answer("/movie/1?", """{"runtime":155}""")
    }

    @Test
    fun aFilmIsLookedUpOnce() = runBlocking {
        answerGladiator()
        FakeWeb.answer("/p.jpg", "picture")
        val film = lookup.find(gladiator)!!
        assertEquals("Gladiator", film.title)
        assertEquals("picture", film.poster?.readText())

        FakeWeb.reset()
        assertEquals(film, lookup.find(gladiator))
        assertTrue(FakeWeb.asked.isEmpty())
    }

    @Test
    fun aMissingPosterIsAskedForAgain() = runBlocking {
        answerGladiator()
        assertNull(lookup.find(gladiator)!!.poster)

        FakeWeb.reset()
        FakeWeb.answer("/p.jpg", "picture")
        assertNotNull(lookup.find(gladiator)!!.poster)
        assertEquals(1, FakeWeb.asked.size)
    }

    @Test
    fun nothingFoundIsKeptButNotAFailure() = runBlocking {
        /* No network: asked again. */
        assertNull(lookup.find(gladiator))
        assertTrue(FakeWeb.asked.isNotEmpty())

        FakeWeb.reset()
        FakeWeb.answer("/search/", """{"results":[]}""")
        assertNull(lookup.find(gladiator))
        assertTrue(FakeWeb.asked.isNotEmpty())

        FakeWeb.reset()
        assertNull(lookup.find(gladiator))
        assertTrue(FakeWeb.asked.isEmpty())
    }

    @Test
    fun aFilmIsKeptPerLanguage() = runBlocking {
        answerGladiator()
        lookup.find(gladiator)
        setInterfaceLanguage("fr")
        FakeWeb.asked.clear()
        lookup.find(gladiator)
        assertTrue(FakeWeb.asked.first().contains("language=fr"))
    }

    @Test
    fun aSeasonsDiscIsASeries() = runBlocking {
        FakeWeb.answer("/search/tv", """{"results":[{"id":7,"name":"Friends","first_air_date":"1994-09-22"}]}""")
        FakeWeb.answer("/tv/7/season/1?", """{"name":"Season 1","air_date":"1994-09-22"}""")
        val film = lookup.find(disc("FRIENDS_S1_D2"))!!
        assertEquals("Friends – Season 1", film.title)
        assertTrue(film.series)
    }

    @Test
    fun aSeriesNamedSoReplacesAFilmThatIsNot() = runBlocking {
        FakeWeb.answer("/search/movie", """{"results":[{"id":1,
            "title":"The Naked Brothers Band: Battle of the Bands","original_language":"en"}]}""")
        FakeWeb.answer("/movie/1?", """{"runtime":70}""")
        FakeWeb.answer("/search/tv", """{"results":[{"id":7,"name":"Band of Brothers"}]}""")
        assertEquals("Band of Brothers",
                     lookup.find(disc("BAND_OF_BROTHERS_DISC1").copy(mainLengthMs = minutes(70)))?.title)
    }

    @Test
    fun aSideIsNamedWithTheFilm() = runBlocking {
        answerGladiator()
        assertEquals("Gladiator – Side A",
                     lookup.find(disc("GLADIATOR_SIDE_A").copy(mainLengthMs = minutes(80)))?.title)
    }

    @Test
    fun nothingIsAskedWithTheLookupOff() = runBlocking {
        settings.setFilmLookup(false)
        assertNull(lookup.find(gladiator))
        assertTrue(FakeWeb.asked.isEmpty())
    }
}
