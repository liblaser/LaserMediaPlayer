package io.github.pierrebog.lasermediaplayer.settings

import io.github.pierrebog.lasermediaplayer.disc.AudioTrackInfo
import io.github.pierrebog.lasermediaplayer.disc.FilmInfo
import io.github.pierrebog.lasermediaplayer.disc.SubtitleTrackInfo
import io.github.pierrebog.lasermediaplayer.testing.disc
import io.github.pierrebog.lasermediaplayer.testing.setInterfaceLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The tracks a disc starts with, and the languages they are told by. */
class TrackDefaultsTest {

    @Before
    fun setUp() = setInterfaceLanguage("fr")

    private fun audio(id: Int, language: String, extension: Int = 0) =
        AudioTrackInfo(id, language, "AC3", "6", extension)

    private val film = disc("X",
        audio = listOf(audio(0, "fr"), audio(1, "en", extension = 3), audio(2, "en"), audio(3, "ja")),
        subtitles = listOf(SubtitleTrackInfo(0, "fr", 9), SubtitleTrackInfo(1, "fr", 0),
                           SubtitleTrackInfo(2, "en", 13)))

    private fun inOriginal(language: String) =
        film.copy(film = FilmInfo("X", null, null, "fr", originalLanguage = language))

    @Test
    fun originalLanguageWithSubtitlesInTheInterfaces() {
        val tracks = defaultTracks(inOriginal("en"), PlaybackDefaults())
        /* Not the commentary, nor the forced subtitles. */
        assertEquals(2, tracks.audioId)
        assertEquals(1, tracks.subtitleId)
        assertFalse(tracks.subtitlesOff)
    }

    @Test
    fun noSubtitlesWhenTheAudioIsUnderstood() {
        val tracks = defaultTracks(inOriginal("fr"), PlaybackDefaults())
        assertEquals(0, tracks.audioId)
        assertNull(tracks.subtitleId)
        assertTrue(tracks.subtitlesOff)
        assertEquals(1, defaultTracks(inOriginal("fr"),
            PlaybackDefaults(noSubtitlesInInterfaceLanguage = false)).subtitleId)
    }

    @Test
    fun firstTrackWhenTheLanguageIsUnknownOrMissing() {
        assertEquals(0, defaultTracks(film, PlaybackDefaults()).audioId)
        assertEquals(0, defaultTracks(film, PlaybackDefaults(audio = "de")).audioId)
        assertNull(defaultTracks(disc("X"), PlaybackDefaults()).audioId)
    }

    @Test
    fun languagesChosen() {
        assertEquals(3, defaultTracks(film, PlaybackDefaults(audio = "ja")).audioId)
        /* Only a commentary's subtitles in English: none. */
        assertNull(defaultTracks(film, PlaybackDefaults(audio = "ja", subtitles = "en")).subtitleId)
        assertNull(defaultTracks(film, PlaybackDefaults(audio = "ja", subtitles = TrackPref.NONE)).subtitleId)
    }

    @Test
    fun codesOfOneLanguage() {
        for ((a, b) in listOf("fr" to "fra", "fr" to "fre", "de" to "ger", "nb" to "no", "no" to "nor",
                              "en" to "English", "en" to "anglais", "EN" to "en"))
            assertTrue("$a and $b", sameLanguage(a, b))
        assertFalse(sameLanguage("fr", "en"))
        assertFalse(sameLanguage("", ""))
        assertFalse(sameLanguage("fr", "xx-not-a-language"))
    }

    @Test
    fun namesOfLanguages() {
        assertEquals("Allemand", languageName("de"))
        assertNull(languageName(""))
        assertEquals("no", languageCode("nor"))
        assertEquals("fr", languageCode("French"))
        assertNull(languageCode("forced"))
    }
}
