package io.github.pierrebog.lasermediaplayer.disc

import io.github.pierrebog.lasermediaplayer.testing.disc
import io.github.pierrebog.lasermediaplayer.testing.minutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a disc is known by and shown as. */
class DiscInfoTest {

    @Test
    fun whatIsRememberedIsKeptByTheDiscsId() {
        assertEquals("DVD_VIDEO|abc", disc("GLADIATOR").copy(discId = "abc").key)
        assertEquals("DVD_VIDEO|GLADIATOR", disc("GLADIATOR").key)
        val cd = disc("Audio CD", DiscKind.CD_AUDIO).copy(cdTracks = listOf(200_000))
        assertEquals("CD_AUDIO|" + tocId(listOf(200_000)), cd.key)
    }

    @Test
    fun titleShown() {
        val dvd = disc("GLADIATOR_DISC_2")
        assertEquals("Gladiator", dvd.displayTitle)
        assertEquals("Disc 2", dvd.discPart)
        assertEquals("Gladiator !", dvd.copy(film = FilmInfo("Gladiator !", "2000", null, "fr")).displayTitle)
        /* A data disc's label is left alone. */
        val data = disc("PHOTOS_DISC_2", DiscKind.DATA)
        assertEquals("PHOTOS_DISC_2", data.displayTitle)
        assertNull(data.discPart)
    }

    @Test
    fun aUniversalDiscIsADvdAudio() {
        val rows = listOf(DiscRow("laser/dvd://1", DiscKind.DVD_VIDEO, PlayMode.MENUS),
                          DiscRow("laser/dvda://1", DiscKind.DVD_AUDIO, PlayMode.DIRECT))
        assertEquals(DiscKind.DVD_AUDIO, disc("X").copy(rows = rows).kind)
    }

    @Test
    fun episodesAreASeriesOnly() {
        val episodes = listOf(EpisodeInfo(1, minutes(25)), EpisodeInfo(2, minutes(25)))
        assertTrue(disc("GLADIATOR").copy(episodes = episodes).seriesEpisodes.isEmpty())
        assertEquals(episodes, disc("FRIENDS_S1_D2").copy(episodes = episodes).seriesEpisodes)
        val series = FilmInfo("Friends", null, null, "en", series = true)
        assertEquals(episodes, disc("GLADIATOR").copy(episodes = episodes, film = series).seriesEpisodes)
    }

    @Test
    fun aVersionsTracks() {
        val disc = disc("X", audio = listOf(AudioTrackInfo(0, "en", "AC3", "6", 0),
                                            AudioTrackInfo(1, "en", "AC3", "2", 3)),
                        subtitles = listOf(SubtitleTrackInfo(0, "fr", 0)))
        val version = VersionInfo(1, minutes(120), 20, audioIds = setOf(0))
        assertEquals(listOf(0), disc.withTracksOf(version).audioTracks.map { it.id })
        /* The disc does not say, or no track would be left: all of them. */
        assertSame(disc, disc.withTracksOf(version.copy(audioIds = null)))
        assertSame(disc, disc.withTracksOf(version.copy(audioIds = setOf(7))))
        assertSame(disc, disc.withTracksOf(null))
    }

    @Test
    fun filesLmpPlays() {
        assertEquals(MediaType.VIDEO, MediaType.of("Film.MKV"))
        assertEquals(MediaType.AUDIO, MediaType.of("song.ogg"))
        assertEquals(MediaType.DISC_IMAGE, MediaType.of("disc.iso"))
        assertEquals(MediaType.NONE, MediaType.of("firmware.bin"))
        assertEquals(MediaType.NONE, MediaType.of("mp3"))
    }
}
