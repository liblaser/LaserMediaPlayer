package io.github.pierrebog.lasermediaplayer.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The order an audio disc's tracks play in. */
class PlayOrderTest {

    /* The tracks played from [start], up to [max] of them. */
    private fun PlayOrder.play(start: Int, max: Int): List<Int> {
        val played = mutableListOf(start)
        while (played.size < max) {
            val current = played.last()
            val next = next(current) ?: break
            advance(current)
            played += next
        }
        return played
    }

    @Test
    fun discsOrder() {
        val order = PlayOrder().apply { resize(4, 0) }
        assertEquals(listOf(0, 1, 2, 3), order.play(0, 10))
        assertEquals(1, order.previous(2))
        assertNull(order.previous(0))
    }

    @Test
    fun repeatStartsAgain() {
        val order = PlayOrder().apply { resize(3, 0); repeat = true }
        assertEquals(listOf(1, 2, 0, 1, 2, 0), order.play(1, 6))
    }

    @Test
    fun shufflePlaysEachTrackOnce() {
        for (seed in 0 until 200) {
            val order = PlayOrder(Random(seed)).apply { resize(8, 5); setShuffle(true, 5) }
            val played = order.play(5, 20)
            assertEquals(5, played.first())
            assertEquals((0..7).toList(), played.sorted())
            /* Back through the tracks played. */
            for (i in played.size - 1 downTo 1) assertEquals(played[i - 1], order.previous(played[i]))
        }
    }

    @Test
    fun shuffleRepeatedNeverPlaysATrackTwiceInARow() {
        for (seed in 0 until 200) {
            val order = PlayOrder(Random(seed)).apply { resize(4, 0); setShuffle(true, 0); repeat = true }
            val played = order.play(0, 40)
            assertEquals(40, played.size)
            played.chunked(4).forEach { assertEquals(listOf(0, 1, 2, 3), it.sorted()) }
            played.zipWithNext().forEach { (a, b) -> assertNotEquals(a, b) }
        }
    }

    @Test
    fun theNextTrackShownIsTheOnePlayed() {
        val order = PlayOrder(Random(1)).apply { resize(5, 0); setShuffle(true, 0); repeat = true }
        val last = order.play(0, 5).last()
        assertEquals(order.next(last), order.next(last))
    }

    @Test
    fun shuffleTurnedOffGoesOnInTheDiscsOrder() {
        val order = PlayOrder(Random(1)).apply { resize(6, 0); setShuffle(true, 3); setShuffle(false, 3) }
        assertEquals(listOf(3, 4, 5), order.play(3, 10))
    }

    @Test
    fun oneTrackOrNone() {
        val order = PlayOrder()
        assertNull(order.next(-1))
        assertTrue(order.resize(1, 0))
        assertFalse(order.resize(1, 0))
        assertNull(order.next(0))
        order.repeat = true
        order.setShuffle(true, 0)
        assertEquals(listOf(0, 0, 0), order.play(0, 3))
    }
}
