package io.github.pierrebog.lasermediaplayer.resume

import io.github.pierrebog.lasermediaplayer.disc.NO_BLURAY_MENU
import io.github.pierrebog.lasermediaplayer.disc.PlayMode
import io.github.pierrebog.lasermediaplayer.testing.FakeContext
import io.github.pierrebog.lasermediaplayer.testing.disc
import io.github.pierrebog.lasermediaplayer.testing.minutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What is remembered of each disc. */
class ResumeStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var store: ResumeStore
    private val film = disc("GLADIATOR").copy(discId = "a")
    private val other = disc("GLADIATOR").copy(discId = "b")

    @Before
    fun setUp() {
        store = ResumeStore(FakeContext(folder.root))
    }

    private fun point(timeMs: Long, lengthMs: Long = minutes(155)) =
        ResumePoint(3, timeMs, lengthMs, PlayMode.MENUS, listOf(NO_BLURAY_MENU))

    @Test
    fun aPointComesBackForItsDiscOnly() {
        store.savePoint(film, point(minutes(40)))
        assertEquals(point(minutes(40)), store.resumePoint(film))
        assertNull(store.resumePoint(other))
    }

    @Test
    fun nothingNearTheStartOrTheEnd() {
        for (time in listOf(30_000L, minutes(154))) {
            store.savePoint(film, point(minutes(40)))
            store.savePoint(film, point(time))
            assertNull("$time", store.resumePoint(film))
        }
        store.savePoint(film, point(31_000))
        assertEquals(31_000L, store.resumePoint(film)?.timeMs)
        /* A length unknown has no end. */
        store.savePoint(film, point(minutes(154), lengthMs = 0))
        assertEquals(minutes(154), store.resumePoint(film)?.timeMs)
    }

    @Test
    fun eachVersionHasItsPoint() {
        store.savePoint(film, point(minutes(40)), version = 1)
        store.savePoint(film, point(minutes(50)), version = 2)
        assertEquals(minutes(40), store.resumePoint(film, 1)?.timeMs)
        assertEquals(minutes(50), store.resumePoint(film, 2)?.timeMs)
        assertNull(store.resumePoint(film))
    }

    @Test
    fun tracksChosen() {
        assertFalse(store.hasTrackChoice(film))
        val choice = TrackChoice(audioId = 0x1100, subtitleId = null, channel = AudioChannel.LEFT,
                                 subtitlesOff = true)
        store.saveTrackChoice(film, choice)
        assertTrue(store.hasTrackChoice(film))
        assertEquals(choice, store.trackChoice(film))
    }

    @Test
    fun versionAndEpisodeZeroAreKept() {
        /* A Blu-ray's titles are numbered from 0. */
        assertNull(store.version(film))
        store.saveVersion(film, 0)
        store.saveEpisode(film, 0)
        assertEquals(0, store.version(film))
        assertEquals(0, store.episode(film))
        assertNull(store.episode(other))
    }
}
