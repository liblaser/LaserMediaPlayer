package io.github.pierrebog.lasermediaplayer.update

import io.github.pierrebog.lasermediaplayer.testing.FakeWeb
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Whether GitHub's latest release is newer than the app. */
class UpdateCheckTest {

    @Before
    fun setUp() = FakeWeb.reset()

    @Test
    fun versions() {
        assertEquals(listOf(1, 2, 3), UpdateCheck.versionOf("v1.2.3"))
        assertEquals(listOf(1, 2, 3), UpdateCheck.versionOf("1.2.3-debug"))
        assertNull(UpdateCheck.versionOf("latest"))
        assertNull(UpdateCheck.versionOf(""))
    }

    @Test
    fun versionsCompareByNumber() {
        assertTrue(UpdateCheck.compare(listOf(0, 2, 10), listOf(0, 2, 9)) > 0)
        assertTrue(UpdateCheck.compare(listOf(0, 3), listOf(0, 2, 9)) > 0)
        assertEquals(0, UpdateCheck.compare(listOf(1, 2), listOf(1, 2, 0)))
        assertTrue(UpdateCheck.compare(listOf(0, 2, 4), listOf(1)) < 0)
    }

    private fun release(tag: String) =
        FakeWeb.answer("/releases/latest", """{"tag_name":"$tag","html_url":"https://example.org/r"}""")

    @Test
    fun aNewerRelease() = runBlocking {
        release("v999.0.0")
        assertEquals(AppUpdate("999.0.0", "https://example.org/r"), UpdateCheck.newer())
    }

    @Test
    fun noNewerRelease() = runBlocking {
        release("v0.0.1")
        assertNull(UpdateCheck.newer())
        FakeWeb.reset()
        release("nightly")
        assertNull(UpdateCheck.newer())
        FakeWeb.reset()
        FakeWeb.answer("/releases/latest", "{}", code = 404)
        assertNull(UpdateCheck.newer())
        /* No network. */
        FakeWeb.reset()
        assertNull(UpdateCheck.newer())
    }
}
