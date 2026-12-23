package android.os

/* Android's, a minute later each time it is asked: the tests do not wait the
 * second MusicBrainz wants between two requests. */
@Suppress("unused")
object SystemClock {
    private var now = 0L

    @JvmStatic
    @Synchronized
    fun elapsedRealtime(): Long {
        now += 60_000
        return now
    }
}
