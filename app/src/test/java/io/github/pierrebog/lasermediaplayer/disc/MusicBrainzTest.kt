package io.github.pierrebog.lasermediaplayer.disc

import io.github.pierrebog.lasermediaplayer.testing.FakeWeb
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

/** An album found from a CD's table of contents, or a DVD-Audio's label. */
class MusicBrainzTest {

    @Before
    fun setUp() = FakeWeb.reset()

    /* The example of MusicBrainz's page on the calculation of disc IDs. */
    private val toc = "1+6+95462+150+15363+32314+46592+63414+80489"
    private val starts = listOf(150L, 15363, 32314, 46592, 63414, 80489, 95462)
    private val lengths = starts.zipWithNext { a, b -> (b - a) * 1000 / 75 }
    private val discId = "49HHV7Eb8UKF3aQiNmu1GR8vKTY-"

    private fun medium(count: Int, lengthMs: Long, extra: String = "") =
        """{"track-count":$count,$extra"tracks":[${(1..count).joinToString(",") {
            """{"title":"Track $it","length":$lengthMs}"""
        }}]}"""

    private fun release(id: String, title: String, vararg media: String) =
        """{"id":"$id","title":"$title","date":"1994-03-28","artist-credit":[{"name":"Pink Floyd"}],
            "media":[${media.joinToString(",")}]}"""

    @Test
    fun discIdOfTheTableOfContents() = runBlocking {
        MusicBrainz.lookUpOrNull(lengths, toc)
        assertTrue(FakeWeb.asked.single().contains("/discid/$discId?toc=$toc&"))
    }

    @Test
    fun tableOfContentsRebuiltFromTheLengths() = runBlocking {
        MusicBrainz.lookUpOrNull(lengths, null)
        assertTrue(FakeWeb.asked.single().contains("/discid/$discId?"))
        /* One of another number of tracks is not used. */
        FakeWeb.asked.clear()
        MusicBrainz.lookUpOrNull(lengths, "1+2+9000+150+4000")
        assertTrue(FakeWeb.asked.single().contains("/discid/$discId?"))
    }

    @Test
    fun albumOfTheDisc() = runBlocking {
        FakeWeb.answer("/discid/", """{"releases":[${release("r1", "The Division Bell",
            medium(6, 200_000, extra = "\"discs\":[{\"id\":\"$discId\"}],"))}]}""")
        val match = MusicBrainz.lookUp(lengths, toc)!!
        assertEquals("The Division Bell", match.album.title)
        assertEquals("Pink Floyd", match.album.artist)
        assertEquals("1994", match.album.year)
        assertEquals("Track 6", match.album.tracks[5].title)
        /* The album's artist is not repeated on its tracks. */
        assertNull(match.album.tracks[0].artist)
        assertEquals(listOf("https://coverartarchive.org/release/r1/front-500"), match.coverUrls)
    }

    @Test
    fun theAlbumRatherThanTheBoxReissuingIt() = runBlocking {
        val three = listOf(200_000L, 200_000, 200_000)
        FakeWeb.answer("/discid/", """{"releases":[
            ${release("r1", "Discovery", medium(3, 200_000), medium(3, 90_000))},
            ${release("r2", "The Division Bell", medium(3, 201_000))}]}""")
        assertEquals("The Division Bell", MusicBrainz.lookUp(three, null)?.album?.title)
    }

    @Test
    fun ofABoxsDiscsTheOneOfTheseLengths() = runBlocking {
        FakeWeb.answer("/discid/", """{"releases":[${release("r1", "Box",
            medium(2, 90_000), medium(2, 200_000).replace("Track", "Song"))}]}""")
        assertEquals("Song 1", MusicBrainz.lookUp(listOf(200_000, 200_000), null)?.album?.tracks?.first()?.title)
    }

    @Test
    fun aCompilationsArtists() = runBlocking {
        FakeWeb.answer("/discid/", """{"releases":[{"title":"Mix","artist-credit":[{"name":"Various Artists"}],
            "media":[{"track-count":1,"tracks":[{"title":"Duet","length":200000,
            "artist-credit":[{"name":"A","joinphrase":" feat. "},{"name":"B"}]}]}]}]}""")
        assertEquals("A feat. B", MusicBrainz.lookUp(listOf(200_000), null)?.album?.tracks?.first()?.artist)
    }

    @Test
    fun unknownDisc() = runBlocking {
        FakeWeb.answer("/discid/", "{}", code = 404)
        assertNull(MusicBrainz.lookUp(lengths, toc))
    }

    @Test
    fun aRequestTurnedDownIsMadeAgain() = runBlocking {
        FakeWeb.answer("/discid/", "", code = 503, times = 1)
        FakeWeb.answer("/discid/", """{"releases":[${release("r1", "Found", medium(6, 200_000))}]}""")
        var busy = 0
        assertEquals("Found", MusicBrainz.lookUp(lengths, toc) { busy++ }?.album?.title)
        assertEquals(2, FakeWeb.asked.size)
        assertEquals(1, busy)
    }

    @Test
    fun noNetworkIsAnError() {
        assertThrows(IOException::class.java) { runBlocking { MusicBrainz.lookUp(lengths, toc) } }
    }

    @Test
    fun dvdAudioFoundByItsLengths() = runBlocking {
        val dvdAudio = "\"format\":\"DVD-Audio\","
        FakeWeb.answer("/release?query=", """{"releases":[
            {"id":"cd","title":"Brothers in Arms","media":[{"format":"CD","track-count":2}]},
            {"id":"far","title":"Brothers in Arms","media":[{$dvdAudio"track-count":2}]},
            {"id":"good","title":"Brothers in Arms","media":[{$dvdAudio"track-count":4}]}]}""")
        FakeWeb.answer("/release/far?", release("far", "Far", medium(2, 100_000, dvdAudio)))
        /* The stereo program, then the multichannel one. */
        FakeWeb.answer("/release/good?", release("good", "Brothers in Arms", medium(4, 201_000, dvdAudio)))
        val match = MusicBrainz.searchDvdAudio("BROTHERS IN ARMS", listOf(200_000, 200_000))!!
        assertEquals("Brothers in Arms", match.album.title)
        assertEquals(2, match.album.tracks.size)
        assertTrue(FakeWeb.asked.none { "/release/cd?" in it })
    }

    /* For what is asked: there is no answer. */
    private suspend fun MusicBrainz.lookUpOrNull(lengthsMs: List<Long>, toc: String?) =
        try {
            lookUp(lengthsMs, toc)
        } catch (_: IOException) {
            null
        }
}
