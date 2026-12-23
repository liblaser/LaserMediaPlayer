package io.github.pierrebog.lasermediaplayer.disc

import io.github.pierrebog.lasermediaplayer.testing.setInterfaceLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The subtitle and audio files that go with a data disc's video. */
class CompanionsTest {

    @Before
    fun setUp() = setInterfaceLanguage("fr")

    private fun file(name: String) = DataEntry(name, "/$name", folder = false, size = 1)

    private fun of(video: String, vararg others: String) =
        Companions.of(file(video), (listOf(video) + others).map(::file))

    @Test
    fun filesNamedAsTheVideo() {
        assertEquals(listOf("film.srt", "Film-commentary.mp3"),
                     of("film.avi", "Film-commentary.mp3", "film.srt", "other.srt", "film.txt", "films.srt")
                         .map { it.entry.name })
    }

    @Test
    fun aFileGoesWithTheVideoItsNameFitsBest() {
        assertEquals(listOf("episode_8.srt"),
                     of("episode_8.avi", "episode_80.avi", "episode_8.srt", "episode_80.srt")
                         .map { it.entry.name })
        assertEquals(listOf("film.srt"),
                     of("film.avi", "film 2.avi", "film.srt", "film 2.srt").map { it.entry.name })
    }

    @Test
    fun languageOfTheName() {
        fun language(name: String) = of("film.avi", name).single().language

        assertEquals("en", language("film.en.srt"))
        assertEquals("en", language("film-eng.srt"))
        assertEquals("fr", language("film.forced.fre.srt"))
        assertEquals("en", language("film English.srt"))
        assertEquals("en", language("film.anglais.srt"))
        assertEquals(null, language("film.srt"))
        assertEquals(null, language("film.forced.srt"))
        assertEquals(null, language("film.sdh.srt"))
    }

    @Test
    fun aVobSubIsItsIdx() {
        assertEquals(listOf("film.idx"), of("film.avi", "film.sub", "film.idx").map { it.entry.name })
        assertEquals(listOf("film.sub"), of("film.avi", "film.sub").map { it.entry.name })
    }

    @Test
    fun onlyAVideoHasCompanions() {
        assertTrue(of("film.mp3", "film.srt").isEmpty())
    }
}
