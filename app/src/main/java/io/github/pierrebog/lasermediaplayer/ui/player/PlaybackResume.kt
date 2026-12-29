package io.github.pierrebog.lasermediaplayer.ui.player

import android.util.Log
import io.github.pierrebog.lasermediaplayer.LASER_TAG
import io.github.pierrebog.lasermediaplayer.LaserApp
import io.github.pierrebog.lasermediaplayer.disc.DiscKind
import io.github.pierrebog.lasermediaplayer.disc.NO_BLURAY_MENU
import io.github.pierrebog.lasermediaplayer.disc.PlayMode
import io.github.pierrebog.lasermediaplayer.resume.ResumePoint
import io.github.pierrebog.lasermediaplayer.ui.home.PlaybackRequest
import kotlinx.coroutines.flow.StateFlow
import org.videolan.libvlc.MediaPlayer

/**
 * Where a playback resumes, and the resume point it leaves - the version of
 * the film it plays with it, a version's point being its own.
 *
 * On the main thread, as [PlayerController].
 *
 * @param shownTime the time playing, as the screen shows it
 */
internal class PlaybackResume(
    private val app: LaserApp,
    private val request: PlaybackRequest,
    private val player: MediaPlayer,
    private val state: StateFlow<PlayerUi>,
    private val shownTime: StateFlow<Long>,
    private val hasDiscMenu: Boolean,
) {
    private val kind = request.row.kind

    private var applied = false
    /* A DVD's resume time, waiting for its title to play - see apply(). */
    private var pendingMs: Long? = null
    private var pendingTitle = -1

    /**
     * Playback has started: goes to the resume point, if there is one, once.
     *
     * Returns the title resumed when the disc plays with its menus: they are
     * skipped, and the choice of tracks applies to that title. Null
     * otherwise.
     */
    fun apply(): Int? {
        if (applied) return null
        val point = request.resume
        if (point == null) {
            /* The version chosen started from the MRL: see PlayerController.start(). */
            applied = true
            return null
        }
        applied = true
        if (point.title >= 0) {
            player.title = point.title
        } else if (kind == DiscKind.BLURAY && point.lengthMs > 0) {
            /* A point saved during a Blu-ray's menus: the film's playlist,
             * found by its length - see save(). */
            titleOfLength(point.lengthMs)?.takeIf { it != player.title }?.let { player.title = it }
        }
        Log.d(LASER_TAG, "resume: title ${point.title} at ${point.timeMs} ms")
        /* With the menus, a DVD plays through libdvdnav, where a title change
         * only moves its virtual machine: a time seek before the title's
         * first block is read fails, and playback with it. The time is set
         * once the title plays. */
        if (hasDiscMenu && kind == DiscKind.DVD_VIDEO && point.title >= 0 &&
            point.title != player.title) {
            pendingMs = point.timeMs
            pendingTitle = point.title
        } else {
            player.time = point.timeMs
        }
        return point.title.takeIf { hasDiscMenu && it >= 0 }
    }

    /** The time of a DVD resumed with its menus, once its title plays. */
    fun applyPending() {
        val timeMs = pendingMs ?: return
        if (player.title != pendingTitle) return
        pendingMs = null
        player.time = timeMs
    }

    /** Played to the end: nothing to resume - in the version played either.
     * A data disc is never resumed. */
    fun saveEnded() {
        if (kind == DiscKind.DATA) return
        app.resume.savePoint(request.disc, ResumePoint(-1, 0, 0))
        playedVersion?.let { app.resume.savePoint(request.disc, ResumePoint(-1, 0, 0), it) }
    }

    /** Where playback is, saved for the next time. */
    fun save() {
        /* Audio - a CD, a DVD's audio part - is not resumed; nor does the
         * audio part replace the point of the DVD's video part. Nor is a
         * data disc. */
        if (kind.isAudio || kind == DiscKind.DATA) return
        if (state.value.ended || state.value.inMenu) {
            Log.d(LASER_TAG, "no resume point: " + if (state.value.ended) "ended" else "in a menu")
            return
        }
        /* The time last shown, which libVLC's TimeChanged gives from what has
         * been played. getTime() is the demuxer's position instead, ahead of
         * it by all that is buffered: on a Blu-ray, some ten seconds. */
        val time = shownTime.value.takeIf { it > 0 } ?: player.time
        if (time <= 0) {
            Log.d(LASER_TAG, "no resume point: no time")
            return
        }
        /* A Blu-ray's menus number the disc's titles, and a BD-J disc plays
         * its film inside its menu's title: going back to that title shows
         * the menu again, which then decides what plays. So the point is the
         * playlist playing, resumed without the menus, where each playlist is
         * a title of its own: found again by its length, as no number is
         * shared between the two ways of playing. */
        val bdMenus = hasDiscMenu && kind == DiscKind.BLURAY
        val title = when (kind) {
            DiscKind.BLURAY -> if (bdMenus) -1 else player.title
            DiscKind.DVD_VIDEO -> player.title
            else -> -1
        }
        val options = if (bdMenus) request.options + NO_BLURAY_MENU else request.options
        /* A version's point is its own, and the version the one shown next:
         * the disc screen shows the point of the version chosen. */
        val length = player.length
        val version = if (bdMenus) versionOfLength(length) else versionOf(title)
        app.resume.savePoint(request.disc, ResumePoint(title, time, length,
                                                       request.row.mode, options),
                             version)
        if (version != null) app.resume.saveVersion(request.disc, version)
        Log.d(LASER_TAG, "resume point: title $title at $time of $length ms, version $version")
    }

    /**
     * The version of the film lasting [lengthMs], give or take a second, as
     * laser.c numbers it; null if none does. A Blu-ray played with its menus
     * shares no title number with the one without them, where the versions
     * were found: its length tells the version instead.
     */
    private fun versionOfLength(lengthMs: Long): Int? {
        if (lengthMs <= 0) return null
        /* A localised title is its version's */
        return request.disc.versions.firstOrNull { v ->
            (listOf(v) + v.variants).any { kotlin.math.abs(it.lengthMs - lengthMs) <= LENGTH_TOLERANCE_MS }
        }?.title
    }

    /**
     * The libVLC title lasting [lengthMs], give or take a second; null if
     * none. Several may: a disc may reach the same film through two titles,
     * one of them without its chapters. Then the one playing - the disc's
     * main title - else the one with the most chapters, else the closest.
     */
    private fun titleOfLength(lengthMs: Long): Int? {
        val playing = player.title
        return player.titles.orEmpty().withIndex()
            .map { (i, t) -> i to kotlin.math.abs(t.duration - lengthMs) }
            .filter { it.second <= LENGTH_TOLERANCE_MS }
            .minWithOrNull(compareBy<Pair<Int, Long>>(
                { if (it.first == playing) 0 else 1 },
                { -(player.getChapters(it.first)?.size ?: 0) },
                { it.second }))?.first
    }

    /**
     * The version of the film a libVLC [title] plays, as laser.c numbers it;
     * null if it plays none. On a DVD, by its number in the disc's title
     * table: dvdnav puts its menu first and numbers the titles from 1,
     * dvdread from 0. On a Blu-ray without its menus, libVLC's title itself;
     * with them, the menus number the titles otherwise.
     */
    fun versionOf(title: Int): Int? {
        if (title < 0 || request.disc.versions.isEmpty()) return null
        val number = when (kind) {
            DiscKind.DVD_VIDEO -> if (request.row.mode == PlayMode.MENUS) title else title + 1
            DiscKind.BLURAY -> if (NO_BLURAY_MENU in request.options) title else return null
            else -> return null
        }
        /* A localised title is its version's */
        return request.disc.versions.firstOrNull { v ->
            v.title == number || v.variants.any { it.title == number }
        }?.title
    }

    /* The last version played: dvdread goes on to the next titles after it,
     * and the end it reaches is that version's end too. */
    private var playedVersion: Int? = null

    fun noteVersion() {
        versionOf(player.title)?.let { playedVersion = it }
    }

    private companion object {
        const val LENGTH_TOLERANCE_MS = 1_000L
    }
}
