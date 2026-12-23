package io.github.pierrebog.lasermediaplayer.ui.home

import io.github.pierrebog.lasermediaplayer.testing.minutes
import org.junit.Assert.assertEquals
import org.junit.Test

/** Times and lengths, as the screens write them. */
class TimesTest {

    @Test
    fun times() {
        assertEquals("0:00", formatTime(0))
        assertEquals("12:40", formatTime(minutes(12) + 40_999))
        assertEquals("1:02:05", formatTime(minutes(62) + 5_000))
    }

    @Test
    fun lengths() {
        assertEquals("59 min", formatDuration(minutes(59)))
        assertEquals("2 h 04 min", formatDuration(minutes(124)))
    }
}
