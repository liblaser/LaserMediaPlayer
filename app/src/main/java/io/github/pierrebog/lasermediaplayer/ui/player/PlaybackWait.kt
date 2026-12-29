package io.github.pierrebog.lasermediaplayer.ui.player

import android.os.Handler
import android.os.SystemClock
import android.util.Log
import io.github.pierrebog.lasermediaplayer.LASER_TAG
import io.github.pierrebog.lasermediaplayer.LaserApp
import io.github.pierrebog.lasermediaplayer.disc.DiscKind
import io.github.pierrebog.lasermediaplayer.drive.LaserDrive
import io.github.pierrebog.lasermediaplayer.ui.home.PlaybackRequest
import io.github.pierrebog.lasermediaplayer.vlc.PlaybackCaches
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.videolan.libvlc.MediaPlayer
import kotlin.concurrent.thread

/**
 * The wait for a playback's first picture.
 *
 * Once playback has gone WAIT_DELAY_MS without a picture, the screen
 * says what it waits for ([PlayerUi.waiting]), until the first picture.
 * What is slow after it - a DVD's keys cracked as its menu leads into the
 * film - is not said.
 *
 * Whether the drive is finding sectors it cannot read, the count of such
 * blocks the drive's polls take says (DriveRepository.unreadable): rising,
 * it is. The caches this playback may fill (PlaybackCaches) are noted
 * too, for the disc screen's warnings: recorded once it has played.
 */
internal class FirstPictureWait(
    private val app: LaserApp,
    private val request: PlaybackRequest,
    private val main: Handler,
    private val state: MutableStateFlow<PlayerUi>,
    private val hasDiscMenu: Boolean,
    private val waking: () -> Boolean,
) {
    private val kind = request.row.kind
    private val deviceName = request.disc.deviceName

    private val caches = PlaybackCaches(app, app.resume)
    /* The cache this playback may fill, as it was before; null if none. */
    private var cacheBefore: PlaybackCaches.Snapshot? = null
    /* The disc's blocks found not to read when playback started - by its
     * classification, or an earlier playback; null until a poll says. */
    private var unreadableAtStart: Int? = null
    private var unreadableSeen = false
    private var over = false
    /* The first picture came: what this playback added to the cache is
     * then what the disc needs, not what was begun and given up. */
    private var pictured = false

    /** Before libVLC starts: the cache as it is. */
    fun start() {
        if (kind.isAudio) return
        /* Every DVD's keys are recorded, for a drive whose region forbids
         * it later. */
        val cache = when (kind) {
            DiscKind.BLURAY -> PlaybackCaches.Cache.DEX.takeIf { hasDiscMenu }
            DiscKind.DVD_VIDEO -> PlaybackCaches.Cache.DVDCSS
            else -> null
        }
        if (cache != null) cacheBefore = caches.snapshot(cache)
        unreadableAtStart = app.drives.unreadable.value[deviceName]
        main.postDelayed(waitWatch, WAIT_DELAY_MS)
    }

    /* Shows the wait, then looks again every WAIT_WATCH_MS whether the drive
     * has found more blocks it cannot read: from then on, that is the
     * wait. */
    private val waitWatch = object : Runnable {
        override fun run() {
            if (over) return
            val count = app.drives.unreadable.value[deviceName]
            val start = unreadableAtStart
            if (start == null) unreadableAtStart = count
            else if (count != null && count > start) unreadableSeen = true
            val wait = if (unreadableSeen) Wait.UNREADABLE else Wait.LOADING
            /* The drive waking before a resume says so first. */
            if (!waking() && state.value.waiting != wait) state.update { it.copy(waiting = wait) }
            main.postDelayed(this, WAIT_WATCH_MS)
        }
    }

    /** The first picture came, or playback ended without one. */
    fun end(firstPicture: Boolean = false) {
        if (over) return
        over = true
        pictured = firstPicture
        main.removeCallbacks(waitWatch)
        if (state.value.waiting != null) state.update { it.copy(waiting = null) }
    }

    /** libVLC has stopped: what this playback added to the cache is
     * recorded, if it showed a picture. */
    fun recordCache() {
        val before = cacheBefore
        if (before != null && pictured) {
            val disc = request.disc
            Thread({ caches.record(disc, before) }, "PlaybackCaches").start()
        }
    }

    private companion object {
        const val WAIT_DELAY_MS = 1_000L
        const val WAIT_WATCH_MS = 500L
    }
}

/**
 * Plays on after a pause, the drive woken first if the pause was long.
 *
 * On the main thread, as [PlayerController].
 *
 * @param stopping whether playback is being stopped, or has been
 */
internal class DriveWaker(
    private val player: MediaPlayer,
    private val main: Handler,
    private val state: MutableStateFlow<PlayerUi>,
    private val driveFd: () -> Int,
    private val stopping: () -> Boolean,
) {
    /* When playback was last paused, on elapsedRealtime(); -1 while it
     * plays. */
    private var pausedSince = -1L
    /** The drive is being woken before a resume. */
    var waking = false
        private set
    /* Whether to play once it is: a second press meanwhile stays paused. */
    private var playAfterWake = false

    /** Waking the drive, to play once it is. */
    val willPlay: Boolean get() = waking && playAfterWake

    fun onPlaying() {
        pausedSince = -1L
    }

    fun onPaused() {
        pausedSince = SystemClock.elapsedRealtime()
    }

    /** The drive being woken, does not play once it is. */
    fun stayPaused() {
        if (!waking) return
        playAfterWake = false
        state.update { it.copy(waiting = null) }
    }

    /** Play or pause pressed as the drive is being woken. */
    fun toggle() {
        playAfterWake = !playAfterWake
        state.update { it.copy(waiting = Wait.WAKING.takeIf { playAfterWake }) }
    }

    /**
     * Plays on - after a pause of WAKE_AFTER_PAUSE_MS or more, once the drive
     * has started its disc again (LaserDrive.wake()): one that went to sleep
     * takes seconds to. Played at once, libVLC's clock ran meanwhile, while
     * its first read waited for the disc: its timestamps came seconds late,
     * and it buffered again, with a longer delay for the rest of the
     * playback.
     */
    fun resume() {
        if (waking) {
            playAfterWake = true
            state.update { it.copy(waiting = Wait.WAKING) }
            return
        }
        val since = pausedSince
        val fd = driveFd()
        if (fd < 0 || since < 0 || SystemClock.elapsedRealtime() - since < WAKE_AFTER_PAUSE_MS) {
            player.play()
            return
        }
        waking = true
        playAfterWake = true
        state.update { it.copy(waiting = Wait.WAKING) }
        thread(name = "laser-wake") {
            val woken = LaserDrive.wake(fd)
            main.post {
                waking = false
                if (state.value.waiting == Wait.WAKING) state.update { it.copy(waiting = null) }
                if (woken) Log.d(LASER_TAG, "drive woken before resuming")
                if (stopping()) return@post
                if (playAfterWake) player.play()
            }
        }
    }

    private companion object {
        /* A pause after which the drive is woken before playing on: liblaser
         * starts the disc after as long without a read. */
        const val WAKE_AFTER_PAUSE_MS = 20_000L
    }
}
