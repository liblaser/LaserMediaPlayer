package io.github.pierrebog.lasermediaplayer.disc

import io.github.pierrebog.lasermediaplayer.testing.minutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What laser.c says of a disc's tracks, versions, episodes and region. */
class TrackListsTest {

    @Test
    fun audioTracks() {
        assertEquals(
            listOf(AudioTrackInfo(0, "fr", "AC3", "6", 0), AudioTrackInfo(3, "en", "DTS", "multi", 3)),
            TrackLists.parseAudio("0,fr,AC3,6,0\n3,en,DTS,multi,3"))
    }

    @Test
    fun subtitleTracks() {
        assertEquals(listOf(SubtitleTrackInfo(0, "fr", 9), SubtitleTrackInfo(1, "en", 0)),
                     TrackLists.parseSubtitles("0,fr,9\n1,en,0"))
    }

    @Test
    fun badLinesAreSkippedAlone() {
        assertEquals(listOf(1), TrackLists.parseAudio("x,fr,AC3,6,0\n1,en,AC3,2,0\n2,fr").map { it.id })
        assertEquals(listOf(1), TrackLists.parseSubtitles("\n1,en,0\n2").map { it.id })
        assertTrue(TrackLists.parseAudio(null).isEmpty())
        assertTrue(TrackLists.parseSubtitles("").isEmpty())
    }

    @Test
    fun tracksSayingNothingAreLeftOut() {
        /* Declared by the disc, without a stream behind them. */
        assertEquals(listOf(0), TrackLists.parseAudio("0,,LPCM,2,0\n1,,,,0").map { it.id })
        assertEquals(listOf(1), TrackLists.parseSubtitles("0,,0\n1,fr,0").map { it.id })
    }

    @Test
    fun versionsOfDifferentLengths() {
        val versions = TrackLists.parseVersions("1,9360000,80,3,1\n2,8220000,75,1,1")
        assertEquals(listOf(2, 1), versions.map { it.title })
        assertEquals(setOf(0, 1), versions[1].audioIds)
        assertEquals(setOf(0), versions[0].audioIds)
        assertTrue(TrackLists.parseVariants("1,9360000,80,3,1\n2,8220000,75,1,1").isEmpty())
    }

    @Test
    fun cutsCloseInLengthWithTheSameTracksAreTwoVersions() {
        /* Terminator 2: the Special Edition, and the extended one. */
        val value = "0,9240000,80,1,1\n1,9402000,84,1,1"
        assertEquals(listOf(0, 1), TrackLists.parseVersions(value).map { it.title })
    }

    @Test
    fun copiesAreOneTitle() {
        assertTrue(TrackLists.parseVersions("4,7200000,20,1,1\n5,7200500,20,1,1").isEmpty())
        assertTrue(TrackLists.parseVariants("4,7200000,20,1,1\n5,7200500,20,1,1").isEmpty())
    }

    @Test
    fun oneLengthIsOneVersionWhateverTheSubtitles() {
        /* The Matrix: the film five times, with other tracks or none said. */
        val value = "1,7846400,38,3,7f\n6,7846400,38,3,80\n13,7846400,38,3,0\n" +
                    "14,7846400,38,0,0\n15,7846400,99,1,0"
        assertTrue(TrackLists.parseVersions(value).isEmpty())
        /* The one with the subtitles chosen is played. */
        val variants = TrackLists.parseVariants("1,7846400,38,3,7f\n6,7846400,38,3,80")
        assertEquals(6, pickVariant(variants, audioId = 0, subtitleId = 7)?.title)
        assertEquals(1, pickVariant(variants, audioId = 0, subtitleId = 1)?.title)
        assertNull(pickVariant(variants, audioId = 0, subtitleId = null))
    }

    @Test
    fun oneCutInSeveralLanguagesIsOneVersion() {
        /* The French title's credits are a little longer. */
        val value = "3,7230000,20,2,1\n1,7200000,20,1,1"
        assertTrue(TrackLists.parseVersions(value).isEmpty())
        val variants = TrackLists.parseVariants(value)
        assertEquals(listOf(1, 3), variants.map { it.title })
        assertEquals(3, pickVariant(variants, audioId = 1, subtitleId = null)?.title)
        assertEquals(1, pickVariant(variants, audioId = 0, subtitleId = 0)?.title)
        assertNull(pickVariant(variants, audioId = null, subtitleId = null))
        /* Every one of them has the track: nothing to tell them apart. */
        assertNull(pickVariant(variants.map { it.copy(audioIds = setOf(0)) }, audioId = 0, subtitleId = null))
    }

    @Test
    fun aBluraysTracksAreItsPids() {
        val versions = TrackLists.parseVersions("0,7200000,20,1,2\n1,8400000,20,3,0",
                                                TrackLists.BLURAY_AUDIO_BASE, TrackLists.BLURAY_SPU_BASE)
        assertEquals(setOf(0x1100), versions[0].audioIds)
        assertEquals(setOf(0x1201), versions[0].subtitleIds)
        assertEquals(setOf(0x1100, 0x1101), versions[1].audioIds)
        /* No mask: the disc does not say. */
        assertNull(versions[1].subtitleIds)
    }

    @Test
    fun episodes() {
        assertEquals(listOf(EpisodeInfo(2, 1500000), EpisodeInfo(3, 1510000)),
                     TrackLists.parseEpisodes("2,1500000\nbad\n3,1510000"))
        assertTrue(TrackLists.parseEpisodes("2,1500000").isEmpty())
        assertTrue(TrackLists.parseEpisodes(null).isEmpty())
    }

    @Test
    fun regions() {
        /* A bit set is a region forbidden: a region-1 disc, a region-2 drive. */
        assertEquals(RegionMismatch(listOf(1), listOf(2)), RegionMismatch.parse("FE,FD"))
        assertEquals(RegionMismatch(listOf(2, 4), listOf(1)), RegionMismatch.parse("f5,fe"))
        assertNull(RegionMismatch.parse("FF,FD"))
        assertNull(RegionMismatch.parse("FE"))
        assertNull(RegionMismatch.parse(null))
    }

    @Test
    fun theatricalCutIsTheOneTmdbTimes() {
        val versions = listOf(VersionInfo(1, minutes(137), 80), VersionInfo(2, minutes(156), 80))
        assertEquals(1, theatricalOf(versions, minutes(137))?.title)
        assertNull(theatricalOf(versions, 0))
        /* Both fit: no telling. */
        assertNull(theatricalOf(listOf(VersionInfo(1, minutes(137), 80), VersionInfo(2, minutes(140), 80)),
                                minutes(138)))
    }
}
