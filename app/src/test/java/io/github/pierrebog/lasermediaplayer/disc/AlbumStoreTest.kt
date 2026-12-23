package io.github.pierrebog.lasermediaplayer.disc

import io.github.pierrebog.lasermediaplayer.testing.FakeContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The albums kept, and the ids they are kept by. */
class AlbumStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val album = AlbumInfo("Title \"quoted\"", null, "1994",
                                  listOf(AlbumTrack("One", null), AlbumTrack(null, "Someone")), null)

    @Test
    fun anAlbumComesBackAsItWasKept() {
        val store = AlbumStore(FakeContext(folder.root))
        store.save("id", album)
        assertEquals(album, store.load("id"))
        assertNull(store.load("other"))
        store.coverFile("id").writeText("picture")
        assertEquals("picture", store.load("id")?.cover?.readText())
    }

    @Test
    fun aDamagedFileIsNoAlbum() {
        val context = FakeContext(folder.root)
        val store = AlbumStore(context)
        store.save("id", album)
        File(context.cacheDir, "albums/id.json").writeText("{\"title\":")
        assertNull(store.load("id"))
    }

    @Test
    fun albumsOfEarlierVersionsAreMoved() {
        val context = FakeContext(folder.root)
        File(context.filesDir, "albums").mkdirs()
        File(context.filesDir, "albums/id.json").writeText("""{"title":"Old"}""")
        assertEquals("Old", AlbumStore(context).load("id")?.title)
        assertFalse(File(context.filesDir, "albums").exists())
    }

    @Test
    fun idsDoNotChange() {
        /* The albums kept, and the CDs' resume points, are found by them. */
        assertEquals("7be9df5a5f1531a41e6d", tocId(listOf(200_000, 180_000)))
        assertEquals("dvda-" + tocId(listOf(200_000)), dvdaId(listOf(200_000)))
        assertNotEquals(tocId(listOf(200_000, 180_000)), tocId(listOf(180_000, 200_000)))
    }
}
