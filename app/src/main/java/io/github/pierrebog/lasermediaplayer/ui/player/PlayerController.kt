package io.github.pierrebog.lasermediaplayer.ui.player

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.util.Log
import androidx.core.net.toUri
import io.github.pierrebog.lasermediaplayer.LASER_TAG
import io.github.pierrebog.lasermediaplayer.LaserApp
import io.github.pierrebog.lasermediaplayer.disc.CompanionFile
import io.github.pierrebog.lasermediaplayer.disc.DiscKind
import io.github.pierrebog.lasermediaplayer.disc.LaserMrl
import io.github.pierrebog.lasermediaplayer.disc.NO_BLURAY_MENU
import io.github.pierrebog.lasermediaplayer.disc.PlayMode
import io.github.pierrebog.lasermediaplayer.drive.DriveConnections
import io.github.pierrebog.lasermediaplayer.drive.LaserDrive
import io.github.pierrebog.lasermediaplayer.drive.UsbDrives
import io.github.pierrebog.lasermediaplayer.resume.AudioChannel
import io.github.pierrebog.lasermediaplayer.resume.ResumePoint
import io.github.pierrebog.lasermediaplayer.resume.TrackChoice
import io.github.pierrebog.lasermediaplayer.settings.TrackPref
import io.github.pierrebog.lasermediaplayer.settings.interfaceLocale
import io.github.pierrebog.lasermediaplayer.settings.languageCode
import io.github.pierrebog.lasermediaplayer.settings.sameLanguage
import io.github.pierrebog.lasermediaplayer.ui.home.PlaybackRequest
import io.github.pierrebog.lasermediaplayer.vlc.PlaybackCaches
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** A chapter of the title playing. [name] is null on a DVD, which has none. */
data class ChapterMark(val startMs: Long, val durationMs: Long, val name: String?)

/** A track of the audio screen. [title] is null until the disc's names are
 * looked up; [durationMs] is 0 when unknown. */
data class PlaylistItem(val title: String?, val durationMs: Long)

/** What a playback is waiting for before its first picture, as far as can be
 * told. A disc's first playback slower than the next ones - a Blu-ray's menus
 * in Java, a DVD the drive's region forbids - the disc screen warns of
 * before (DiscWarnings): not said again here. */
enum class Wait {
    /** Nothing known to be slow. */
    LOADING,
    /** The drive is finding sectors it cannot read - as some copy
     * protections put on a disc on purpose - each costing it retries. */
    UNREADABLE,
    /** Resuming after a long pause: the drive, which may have gone to
     * sleep meanwhile, starts its disc again first - see togglePause(). */
    WAKING,
}

/** The state of the player screen, but for the time, which changes several
 * times a second: see [PlayerController.time]. */
data class PlayerUi(
    val playing: Boolean = false,
    /** Playback was asked for and has not begun yet: the disc is starting. */
    val starting: Boolean = true,
    val lengthMs: Long = 0,
    /** A DVD or Blu-ray menu is showing: the arrows go to the disc, and
     * there is no time to show nor seek in. */
    val inMenu: Boolean = false,
    /** The menu showing is a Blu-ray's pop-up, asked for over the film: the
     * Back key closes it rather than leave the film. */
    val popup: Boolean = false,
    /** The menu showing is a DVD's, opened over its film: the Back key goes
     * back to the film rather than leave it. */
    val filmBehind: Boolean = false,
    val ended: Boolean = false,
    val error: Boolean = false,
    /** The error is a protected Blu-ray failing to open: its keys are most
     * likely missing from the key file. */
    val aacsError: Boolean = false,
    /** The current title's chapters, and the one playing (-1: none). */
    val chapters: List<ChapterMark> = emptyList(),
    val chapter: Int = -1,
    /** The audio screen's tracks, and the one playing (-1: not yet known). */
    val playlist: List<PlaylistItem> = emptyList(),
    val current: Int = -1,
    /** The playlist is the title's chapters (DVD-Audio), not media (CD). */
    val byChapter: Boolean = false,
    /** The playlist in a random order, and starting again at its end: the
     * audio screen's buttons, remembered in the options (PlayOrder). */
    val shuffle: Boolean = false,
    val repeat: Boolean = false,
    /** The tracks chosen, on the disc screen or during playback. */
    val tracks: TrackChoice = TrackChoice(null, null),
    /** The tracks playing, as the disc lists them: what the controls show.
     * The choice until libVLC says otherwise - its default, or a track the
     * choice could not find. */
    val selected: TrackChoice = TrackChoice(null, null),
    /** The picture's shape, width over height, its pixels' aspect included;
     * 0 until the video is known. */
    val videoAspect: Float = 0f,
    /** The video's frame rate, in frames per second; 0 until known. The
     * screen asks the display for a refresh rate it divides (DisplayRate). */
    val frameRate: Float = 0f,
    /** The picture fills the screen, cropped, rather than fitting in it:
     * chosen for the disc, and remembered. */
    val fill: Boolean = false,
    /** Playback has taken a while and shows no picture yet: what it waits
     * for. Null otherwise, and from the first picture on. */
    val waiting: Wait? = null,
    /** A data disc's file: its audio and subtitle tracks, as libVLC lists
     * them, and the files accompanying it - the sheets' choices instead of
     * the disc's lists. Null for any other disc. */
    val fileTracks: FileTracks? = null,
) {
    /** Where the playlist's current track starts in what libVLC plays: a CD
     * track is a media of its own, a DVD-Audio track a chapter of the title. */
    val itemStartMs: Long
        get() = if (byChapter) chapters.getOrNull(current)?.startMs ?: 0 else 0
    val itemLengthMs: Long
        get() = playlist.getOrNull(current)?.durationMs?.takeIf { it > 0 } ?: lengthMs
}

/**
 * One audio or subtitle track of a data disc's file: the file's own, or a
 * file accompanying it, played as a slave (see [CompanionFile]).
 *
 * @param id libVLC's track id
 * @param language as the file gives it - a code, or a name - or the one
 *                 an accompanying file's name ends with; null if unknown
 * @param title what the file calls the track - "Commentary" - or null
 */
data class FileTrack(val id: String, val language: String?, val title: String?)

/** A data disc's file's tracks, and those playing (null: none). Nothing of
 * them is remembered. */
data class FileTracks(
    val audio: List<FileTrack> = emptyList(),
    val subtitles: List<FileTrack> = emptyList(),
    val audioSelected: String? = null,
    val subtitleSelected: String? = null,
)

/**
 * One playback, from taking the drive to letting it go.
 *
 * Every libVLC call is in this class, checked against libvlcjni's VLC 4
 * MediaPlayer.java. libvlcjni delivers its events on the main thread, where
 * this object is used.
 *
 * The drive is let go only once libVLC reports Stopped: the native modules
 * release the liblaser token in their Close(), which has run by then. Its
 * tray is locked meanwhile; its eject button stops playback, then opens it
 * ([closeAndEject]).
 */
class PlayerController(private val app: LaserApp, private val request: PlaybackRequest) {

    /** The arrow pad over a disc menu, from the options. */
    val menuArrows: Boolean get() = app.settings.playback.value.menuArrows

    /** The time of day with the controls, from the options. */
    val clock: Boolean get() = app.settings.playback.value.clock

    private val player = MediaPlayer(app.engine.libVlc)
    private val main = Handler(Looper.getMainLooper())
    private val deviceName = request.disc.deviceName
    /* What is being played: a universal disc's video part is a DVD-Video. */
    private val kind = request.row.kind

    /** The audio screen's: it plays on out of sight, where a film pauses. */
    val audio = kind.isAudio || request.audioFiles

    /** DVD-Audio played through its audio zone: one track per chapter. */
    private val playlistByChapter = kind == DiscKind.DVD_AUDIO

    /* A data disc's file to start with: the one asked for, or with shuffle,
     * a folder's audio file drawn at random. */
    private val firstFile = if (kind == DiscKind.DATA && request.audioFiles && request.files.size > 1 &&
                                app.settings.shuffle.value) request.files.indices.random()
                            else request.startIndex
    /* A CD's or a DVD-Audio's track list is known from classification:
     * shown before the disc has listed its tracks. */
    private val _state = MutableStateFlow(PlayerUi(byChapter = playlistByChapter,
                                                   tracks = request.tracks,
                                                   selected = request.tracks,
                                                   playlist = if (kind == DiscKind.DATA) filesPlaylist()
                                                   else namedPlaylist(
                                                       if (playlistByChapter) request.disc.dvdaTracks
                                                       else request.disc.cdTracks),
                                                   current = if (kind == DiscKind.DATA) firstFile
                                                             else -1,
                                                   shuffle = app.settings.shuffle.value,
                                                   repeat = app.settings.repeat.value,
                                                   /* Nothing is remembered of a data disc. */
                                                   fill = request.row.kind != DiscKind.DATA &&
                                                       app.resume.fillScreen(request.disc),
                                                   fileTracks = if (request.row.kind == DiscKind.DATA &&
                                                                    !request.audioFiles) FileTracks()
                                                                else null))
    val state: StateFlow<PlayerUi> = _state.asStateFlow()

    private val _time = MutableStateFlow(0L)
    /** The time playing, in milliseconds. Apart from [state], for what shows
     * it alone to follow it - the seek bars -, not the whole screen. */
    val time: StateFlow<Long> = _time.asStateFlow()

    /* The order the audio screen's tracks play in. Its round starts from the
     * first track played - the file chosen, else the first - once known
     * ([orderStarted]). */
    private val order = PlayOrder().apply {
        val ui = _state.value
        repeat = ui.repeat
        setShuffle(ui.shuffle, ui.current)
        resize(ui.playlist.size, ui.current)
    }
    private var orderStarted = _state.value.current >= 0
    /* A DVD-Audio chapter asked for, not reached yet: the chapter changes
     * before it are not playback going on. */
    private var chapterTarget = -1
    /* The DVD-Audio time at which its current chapter was entered; -1 after
     * a jump, until the time comes. */
    private var chapterEnteredMs = -1L
    /* A DVD-Audio played to its end, started again: the chapter to go to
     * once it plays. */
    private var pendingChapter = -1

    /** A VCD: its chapters are its tracks. */
    val isVcd = kind == DiscKind.VIDEO_CD

    /** A DVD or a Blu-ray played with its menus: the disc's menu can be called
     * up, and the menus decide the tracks - the choice is not applied, but in
     * [choiceTitle]. */
    val hasDiscMenu = kind.isFilm &&
        request.row.mode == PlayMode.MENUS && NO_BLURAY_MENU !in request.options

    private var started = false
    private var mediaSet = false
    private var closing = false
    /* The eject button was pressed: the tray opens once libVLC has stopped. */
    private var ejectWhenStopped = false
    private var finished = false
    /* startPlayback() was called: endPlayback() is owed, and only then - the
     * drive counts its playbacks. */
    private var driveTaken = false
    /* The drive's descriptor, -1 until it is open. */
    private var driveFd = -1
    /* When playback was last paused, on elapsedRealtime(); -1 while it
     * plays. */
    private var pausedSince = -1L
    /* The drive is being woken before a resume (togglePause()), and whether
     * to play once it is: a second press meanwhile stays paused. */
    private var waking = false
    private var playAfterWake = false
    private var resumeApplied = false
    /* A DVD's resume time, waiting for its title to play - see applyResume(). */
    private var pendingResumeMs: Long? = null
    private var pendingResumeTitle = -1
    private var layout: VLCVideoLayout? = null
    /* The picture is cropped to the layout: the choice, where it applies. */
    private var cropped = false
    /* The title each chosen track was last selected in: a DVD title (or
     * the film after the menus) brings new ES, so the choice is applied
     * again in each title. */
    private var audioTitle: Int? = null
    private var subtitleTitle: Int? = null
    /* With the menus, the one title the choice applies to: the title a DVD
     * resumes, which skips the menus, or the one a track was picked in
     * during playback. Until a menu comes up after it has been reached: the
     * first-play menu shown before a resumed title changes nothing. */
    private var choiceTitle: Int? = null
    private var choiceReached = false

    /* An audio CD opens as a directory: the cdda access lists one subitem
     * per track and ends at once. The tracks are then played one by one. */
    private var subItems: List<IMedia>? = null
    /* A track is being changed: the old one's end is not the end of a track. */
    private var switching = false
    /* Playback started once: a later error is not the disc failing to open. */
    private var playedOnce = false

    /* A data disc's video file, or disc image: its tracks are libVLC's, and
     * the files accompanying it are added to them (see addNextSlave()). */
    private val fileMode = _state.value.fileTracks != null
    /* The accompanying files still to add, one at a time: the tracks a
     * slave brings are told from the file's by appearing after it is added. */
    private val slavesToAdd = ArrayDeque(request.companions)
    private var slaveAwaited: CompanionFile? = null
    private var slavesStarted = false
    /* The tracks of the slave's type listed before it was added. */
    private var slaveKnown: Set<String> = emptySet()
    /* The slaves' tracks, by libVLC id. */
    private val slaveTracks = HashMap<String, CompanionFile>()
    /* The default tracks are chosen once, every slave added. */
    private var fileDefaultsApplied = false
    /* The slave awaited brought tracks, and may bring more: settled after a
     * moment without any. */
    private val slaveSettled = Runnable {
        slaveAwaited = null
        addNextSlave()
    }
    /* Or brought none - a file libVLC cannot read. */
    private val slaveTimeout = Runnable {
        slaveAwaited?.let { Log.w(LASER_TAG, "${it.entry.name}: no track from it") }
        slaveAwaited = null
        addNextSlave()
    }

    /* A DVD without its menus: dvdread plays the title asked for - the
     * version chosen, an episode, the main title, the title resumed - then
     * goes on to the next ones: extras, trailers, a protection's decoys.
     * Playback stops when it leaves that title, once reached. A Blu-ray's
     * episode or version, without the menus: see selectEpisode(); with
     * neither chosen, the main playlist the key database names, when
     * libbluray's main title is another (DiscInfo.blurayMainTitle) - not
     * for a resume point found by its length, which applyResume() finds.
     * Numbered as libVLC numbers them, from 0; -1 when unknown, and dvdread
     * goes on. */
    private val titleToPlay = when (kind) {
        DiscKind.DVD_VIDEO ->
            if (request.row.mode != PlayMode.NO_MENUS) -1
            else request.resume?.title?.takeIf { it >= 0 } ?: request.startTitle?.let { it - 1 } ?: -1
        DiscKind.BLURAY -> {
            val chosen = request.startTitle?.takeIf { start ->
                request.disc.seriesEpisodes.any { it.title == start } || versionOf(start) != null
            }
            val start = chosen ?: request.disc.blurayMainTitle
                ?.takeIf { request.resume?.let { it.title >= 0 } != false }
            if (NO_BLURAY_MENU !in request.options || start == null) -1
            else request.resume?.title?.takeIf { it >= 0 } ?: start
        }
        else -> -1
    }
    private var titleReached = false

    /**
     * Opens the drive and starts playback, into [layout] for a video, or
     * without any for the audio screen.
     */
    fun start(layout: VLCVideoLayout?) {
        if (started) return
        started = true

        val device = UsbDrives.byName(app, deviceName)
        val connection = device?.let { DriveConnections.open(app, it) }
        /* From the title asked for, else the demuxer's own start: the
         * row's "#title" is for a player that does not choose. A data
         * disc's file asked for. */
        val mrl = if (kind == DiscKind.DATA)
            connection?.let { c ->
                request.files.getOrNull(firstFile)?.let { LaserMrl.dataFile(c.fileDescriptor, it.path) }
            }
        else connection?.let { LaserMrl.withFd(request.row.mrl, it.fileDescriptor) }
            ?.let { LaserMrl.withTitle(it, request.startTitle) }
        if (mrl == null) {
            Log.w(LASER_TAG, "cannot open $deviceName for playback")
            _state.update { it.copy(starting = false, error = true) }
            return
        }
        app.drives.startPlayback(deviceName)
        if (audio) app.drives.setAudioPlaying(true)
        headphones.start()
        driveTaken = true
        driveFd = connection?.fileDescriptor ?: -1
        if (hasDiscMenu && kind == DiscKind.BLURAY) main.postDelayed(menuWatch, MENU_WATCH_MS)
        prepareWait()

        if (kind == DiscKind.DATA) {
            /* A data disc's files: one media each, played one after the
             * other as a CD's tracks are (subItems), from the one asked
             * for. */
            val files = request.files.map { file ->
                Media(app.engine.libVlc, LaserMrl.dataFile(driveFd, file.path).toUri()).also(::addOptions)
            }
            subItems = files
            player.media = files[firstFile]
        } else {
            val media = Media(app.engine.libVlc, mrl.toUri())
            addOptions(media)
            player.media = media
            media.release()
        }
        mediaSet = true

        if (layout != null) attach(layout)
        /* No media title drawn over the first seconds of the picture. */
        player.setVideoTitleDisplay(MediaPlayer.Position.Disable, 0)
        player.setEventListener(::onEvent)
        player.play()
        Log.d(LASER_TAG, "playing $mrl " +
              if (kind == DiscKind.DATA) "(${request.files.size} file(s))" else "${request.options}")
    }

    /*
     * Without the menus, the language of the audio track chosen for the
     * disc, if any: libVLC starts on a track of it, rather than on one of
     * LMP's language that applyTracks() then replaces - each switch
     * restarting the decoder, twice at Terminator 2's start. Not with the
     * menus, where the disc's choice of tracks holds outside the title the
     * choice was made in.
     */
    private fun chosenAudioLanguage(): String? {
        if (hasDiscMenu) return null
        val id = request.tracks.audioId ?: return null
        return request.disc.audioTracks.firstOrNull { it.id == id }?.language
            ?.takeIf { it.isNotBlank() && it != "und" }
    }

    /** The options of a playback's [media]. */
    private fun addOptions(media: Media) {
        request.options.forEach { media.addOption(it) }
        /* The disc menus, and the audio by default, in LMP's language - the
         * one chosen in its options, which may not be the system's that
         * VlcEngine gave libVLC at start: the player's language, as on a DVD
         * player, not the disc's choice of tracks, which the menus make.
         *
         * Not the audio of a Blu-ray played with its menus: libVLC's track
         * selection switches to a track of the preferred language as soon as
         * it appears, over the one bluray.c selects for the disc - ignoring
         * that bluray.c makes the others unselectable. Terminator 2's French
         * menus picked the French track; the first English one to appear
         * after it, a commentary, replaced it. "any": every language is
         * preferred alike, and a track only replaces one of a higher
         * priority, which bluray.c's are not. Not empty, which libVLC drops
         * as an invalid value: VlcEngine's --audio-language then applied.
         * The disc hears of no preferred audio language - libbluray's
         * default, English - and its own menus choose. */
        interfaceLocale().language.takeIf { it.isNotEmpty() }?.let { lang ->
            media.addOption(":menu-language=$lang")
            media.addOption(when {
                hasDiscMenu && kind == DiscKind.BLURAY -> ":audio-language=any"
                /* A data disc's file: the language the options want, else
                 * the track the file marks as its default ("any"). */
                kind == DiscKind.DATA -> ":audio-language=${fileAudioLanguage() ?: "any"}"
                else -> ":audio-language=${chosenAudioLanguage() ?: lang}"
            })
        }
        /* Hardware decoding, per video codec, from the options: MediaCodec
         * first - not forced, the software decoder after it - and the codecs
         * switched off left to the software decoder by VLC's
         * mediacodec-exclude, stream by stream. A Blu-ray's H.264 film is
         * then decoded by the device while its MPEG-2 menus are not, which
         * an old device's MPEG-2 decoder may get wrong. */
        if (kind == DiscKind.VIDEO_CD || kind.isFilm || kind == DiscKind.DATA) {
            media.setHWDecoderEnabled(true, false)
            app.settings.playback.value.softwareCodecs.takeIf { it.isNotEmpty() }?.let {
                media.addOption(":mediacodec-exclude=" + it.joinToString(","))
            }
        }
        speedOption?.let { media.addOption(it) }
        /* A CD's names are the disc's already (AlbumLookup): its CD-Text,
         * which some drives take seconds to say a disc has none of, is not
         * read again. */
        if (kind == DiscKind.CD_AUDIO) media.addOption(":no-cdda-cdtext")
    }

    /**
     * Moves the picture to [layout]: the video screen's layout changes with
     * the orientation, and the new view comes before the old one goes.
     */
    fun attach(layout: VLCVideoLayout) {
        if (this.layout === layout || finished) return
        /* Out of sight: attached on return, by toForeground(). */
        if (inBackground) {
            this.layout = layout
            return
        }
        if (this.layout != null) player.detachViews()
        player.attachViews(layout, null, true, false)
        this.layout = layout
        /* The scale belongs to the views: set again on each. */
        applyScale()
    }

    /** Fills the screen with the picture, cropped, or fits it whole; saved
     * for the disc. */
    fun chooseFill(fill: Boolean) {
        /* Nothing is remembered of a data disc. */
        if (kind != DiscKind.DATA) app.resume.saveFillScreen(request.disc, fill)
        _state.update { it.copy(fill = fill) }
    }

    /**
     * Crops the picture to the layout, or fits it whole. The screen decides,
     * from the choice: there only when the picture's shape is not the
     * screen's, and not in portrait, whose band fits the picture.
     */
    fun setCropped(cropped: Boolean) {
        if (this.cropped == cropped) return
        this.cropped = cropped
        applyScale()
    }

    private fun applyScale() {
        if (layout == null || finished) return
        player.videoScale = if (cropped) MediaPlayer.ScaleType.SURFACE_FIT_SCREEN
                            else MediaPlayer.ScaleType.SURFACE_BEST_FIT
    }

    fun detach(layout: VLCVideoLayout) {
        if (this.layout !== layout || finished) return
        if (!inBackground) player.detachViews()
        this.layout = null
    }

    /* ---- paused by LMP: a call, another app, out of sight -------------- */

    /** Another app has the sound for a moment - a call: playback is held,
     * and goes on by itself after it if it played. */
    private var held = false
    private var playAfterHold = false

    /* Playing, or about to: the disc starting, a track changing, the drive
     * waking before a resume. */
    private fun goingToPlay(): Boolean {
        val ui = _state.value
        return !ui.ended && !ui.error &&
            (ui.playing || ui.starting || switching || waking && playAfterWake)
    }

    /* Not playing yet, it is paused as soon as it does - see Event.Playing. */
    private fun hold() {
        if (finished || closing) return
        if (!held) playAfterHold = goingToPlay()
        held = true
        pauseNow()
    }

    private fun unhold() {
        if (!held) return
        held = false
        if (!playAfterHold || finished || closing) return
        playAfterHold = false
        /* Still starting: it plays by itself. */
        if (!_state.value.starting) resume()
    }

    /* Pauses, for the user to play on: another app plays, the headphones
     * are gone, the film is out of sight. */
    private fun pauseForUser() {
        held = false
        playAfterHold = false
        pauseNow()
    }

    private fun pauseNow() {
        if (waking) {
            playAfterWake = false
            _state.update { it.copy(waiting = null) }
        }
        if (!finished && !closing && player.isPlaying) player.pause()
    }

    private val focus = AudioFocus(app, audio, object : AudioFocus.Listener {
        override fun onFocusLost() = pauseForUser()
        override fun onFocusPaused() = hold()
        override fun onFocusBack() = unhold()
        override fun onFocusDucked(on: Boolean) {
            if (!finished) player.setVolume(if (on) DUCKED_VOLUME else FULL_VOLUME)
        }
    })
    private val headphones = HeadphoneWatch(app) {
        Log.d(LASER_TAG, "headphones gone: paused")
        pauseForUser()
    }

    /*
     * Playback began, or went on: the sound is taken from the other apps,
     * else it pauses - during a call. Played on from the notification long
     * after a pause, the service may not be back in the foreground yet, and
     * Android 15 and later refuse the focus until it is: asked again.
     */
    private fun takeFocus(tries: Int = 0) {
        if (finished || closing || held) return
        if (focus.take()) return
        if (audio && inBackground && tries < FOCUS_TRIES) {
            main.postDelayed({ if (_state.value.playing) takeFocus(tries + 1) }, FOCUS_RETRY_MS)
            return
        }
        Log.i(LASER_TAG, "audio focus refused: paused")
        player.pause()
    }

    /* Audio, the screen off: the processor stays awake between two reads and
     * two tracks too. Released in a pause. A film keeps the screen on. */
    private val wakeLock = (app.getSystemService(Context.POWER_SERVICE) as PowerManager)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LaserMediaPlayer:audio")
        .apply { setReferenceCounted(false) }

    /* No timeout: a disc's length, whatever it is - released with the
     * playback at the latest. */
    @SuppressLint("WakelockTimeout")
    private fun keepAwake(on: Boolean) {
        if (!audio) return
        if (on) wakeLock.acquire() else if (wakeLock.isHeld) wakeLock.release()
    }

    /** Out of sight, between toBackground() and toForeground(). */
    private var inBackground = false

    /** The video track playing when the app left the screen. */
    private var videoTrackBefore: String? = null
    /** Left as the disc's menu played: it plays on once back. */
    private var menuLeft = false
    /** Left as the film started: paused as soon as it plays. */
    private var pauseOnceStarted = false
    /** Left: no picture until playback goes on - see showPicture(). */
    private var pictureOff = false
    /** The video track selected again, its video output not there yet. */
    private var pictureAwaited = false
    /** Asked for without a picture: done once it is back - pictureBack(). */
    private var seekOnceBack: Long? = null
    private var menuOnceBack = false

    /**
     * The app left the screen - Home, the screen off. Audio plays on
     * (PlaybackService). A film pauses, until the user plays it on; a
     * disc's menu, which shows no pause button, until LMP is back. Its
     * window's surface goes, and
     * libVLC's video output would go on drawing on the dead one, the
     * picture black on return: the picture stops too - the video track
     * unselected, the views detached.
     */
    fun toBackground() {
        if (finished || inBackground) return
        inBackground = true
        if (audio) return
        val ui = _state.value
        val menu = ui.inMenu || ui.starting && hasDiscMenu && request.resume == null
        menuLeft = menu && goingToPlay()
        pauseOnceStarted = ui.starting && !menuLeft
        pauseForUser()
        /* Left again before the film was played on: the one known already. */
        videoTrackBefore = player.getSelectedTrack(IMedia.Track.Type.Video)?.id ?: videoTrackBefore
        pictureOff = true
        pictureAwaited = false
        player.unselectTrackType(IMedia.Track.Type.Video)
        if (layout != null) player.detachViews()
    }

    /**
     * Back on the screen: the views attached again. A menu plays on; the
     * film stays paused, the screen black, and libVLC is asked nothing until
     * it plays: with the video track selected again and a seek to draw its
     * picture, both in the pause, VLC's input thread hung on a phone, and
     * nothing played any more.
     */
    fun toForeground() {
        if (finished || !inBackground) return
        inBackground = false
        if (audio) return
        layout?.let {
            player.attachViews(it, null, true, false)
            applyScale()
        }
        if (menuLeft) {
            menuLeft = false
            held = false
            if (!_state.value.starting) resume()
        }
    }

    /*
     * Playing on after toForeground(): the video track selected again, which
     * starts a video output on the new surface. Any track the disc selected
     * meanwhile is unselected first, the video output it started having had
     * no surface; the track playing when the app left, if it still exists -
     * a Blu-ray's change from one clip to the next makes new ones - else the
     * first.
     */
    private fun showPicture() {
        if (!pictureOff || inBackground) return
        pictureOff = false
        val tracks = player.getTracks(IMedia.Track.Type.Video)
        val track = tracks?.firstOrNull { it.id == videoTrackBefore } ?: tracks?.firstOrNull()
        videoTrackBefore = null
        player.unselectTrackType(IMedia.Track.Type.Video)
        pictureAwaited = true
        if (track == null) {
            pictureBack()
            return
        }
        player.selectTrack(track.id)
    }

    /* The video output is up again: what was asked for without a picture is
     * done. */
    private fun pictureBack() {
        if (!pictureAwaited) return
        pictureAwaited = false
        val seek = seekOnceBack
        seekOnceBack = null
        if (menuOnceBack) {
            menuOnceBack = false
            openDiscMenu()
        } else if (seek != null) seekTo(seek)
    }

    fun togglePause() {
        if (finished) return
        /* A headset's key, a film out of sight: it waits there. */
        if (inBackground && !audio) return
        /* Played on during a call: the focus is asked for again. */
        if (held) {
            held = false
            playAfterHold = false
            resume()
            return
        }
        /* Played before the film left as it started has paused. */
        if (pauseOnceStarted) {
            pauseOnceStarted = false
            return
        }
        if (waking) {
            playAfterWake = !playAfterWake
            _state.update { it.copy(waiting = Wait.WAKING.takeIf { playAfterWake }) }
            return
        }
        if (player.isPlaying) player.pause() else resume()
    }

    /*
     * Plays on - after a pause of WAKE_AFTER_PAUSE_MS or more, once the drive
     * has started its disc again (LaserDrive.wake()): one that went to sleep
     * takes seconds to. Played at once, libVLC's clock ran meanwhile, while
     * its first read waited for the disc: its timestamps came seconds late,
     * and it buffered again, with a longer delay for the rest of the
     * playback.
     */
    private fun resume() {
        if (waking) {
            playAfterWake = true
            _state.update { it.copy(waiting = Wait.WAKING) }
            return
        }
        val since = pausedSince
        val fd = driveFd
        if (fd < 0 || since < 0 || SystemClock.elapsedRealtime() - since < WAKE_AFTER_PAUSE_MS) {
            player.play()
            return
        }
        waking = true
        playAfterWake = true
        _state.update { it.copy(waiting = Wait.WAKING) }
        thread(name = "laser-wake") {
            val woken = LaserDrive.wake(fd)
            main.post {
                waking = false
                if (_state.value.waiting == Wait.WAKING) _state.update { it.copy(waiting = null) }
                if (woken) Log.d(LASER_TAG, "drive woken before resuming")
                if (closing || finished) return@post
                if (playAfterWake) player.play()
            }
        }
    }

    /**
     * Moves playback by [deltaMs] from the time shown - TimeChanged's, from
     * what has been played. Not from getTime(), the demuxer's position: on a
     * Blu-ray, ahead of the picture by all that is buffered, which every
     * step would add to its own.
     */
    fun seekBy(deltaMs: Long) {
        if (finished) return
        val shown = _time.value.takeIf { it > 0 } ?: player.time
        seekTo(shown + deltaMs)
    }

    fun seekTo(timeMs: Long) {
        if (finished || _state.value.inMenu) return
        val length = player.length
        val target = if (length > 0) timeMs.coerceIn(0, length - 1) else timeMs.coerceAtLeast(0)
        /* Back from Home, no picture yet: once there is one. */
        if (pictureOff || pictureAwaited) {
            seekOnceBack = target
            onTime(target)
            return
        }
        player.time = target
        _time.value = target
    }

    /** Sends a remote key to the disc's menu. */
    fun navigate(action: NavAction) {
        if (finished) return
        playMenuOn()
        player.navigate(
            when (action) {
                NavAction.UP -> MediaPlayer.Navigate.Up
                NavAction.DOWN -> MediaPlayer.Navigate.Down
                NavAction.LEFT -> MediaPlayer.Navigate.Left
                NavAction.RIGHT -> MediaPlayer.Navigate.Right
                NavAction.ACTIVATE -> MediaPlayer.Navigate.Activate
            }
        )
    }

    /**
     * A tap on a disc menu, at ([x], [y]) in the window: a mouse click for
     * libVLC, on the video view. VLC turns the view's coordinates into the
     * picture's, and the dvdnav and bluray demuxers its move and press into
     * a button's selection and activation. Sent once the tap is complete:
     * VLC activates on the press. Taps beside the picture are dropped.
     */
    fun tapMenu(x: Float, y: Float) {
        if (finished || !_state.value.inMenu) return
        playMenuOn()
        val view = videoView() ?: return
        val at = IntArray(2)
        view.getLocationInWindow(at)
        val vx = (x - at[0]).roundToInt()
        val vy = (y - at[1]).roundToInt()
        if (vx !in 0 until view.width || vy !in 0 until view.height) return
        val vout = player.vlcVout
        vout.sendMouseEvent(MotionEvent.ACTION_DOWN, 0, vx, vy)
        vout.sendMouseEvent(MotionEvent.ACTION_UP, 0, vx, vy)
    }

    /* A menu paused by LMP - a call, another app - has no button to play
     * on: any key or tap for it does. */
    private fun playMenuOn() {
        val ui = _state.value
        if (ui.inMenu && !ui.playing && !ui.starting && ui.waiting != Wait.WAKING) togglePause()
    }

    /** The view libVLC draws the video in, VLC's window: inside the layout,
     * placed and sized by libvlcjni. */
    private fun videoView(): View? {
        val root = layout ?: return null
        fun find(v: View): View? {
            if ((v is SurfaceView || v is TextureView) && v.id != View.NO_ID) {
                val name = runCatching { v.resources.getResourceEntryName(v.id) }.getOrNull()
                if (name == "surface_video" || name == "texture_video") return v
            }
            if (v is ViewGroup)
                for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
            return null
        }
        return find(root) ?: root
    }

    /**
     * The disc's menu: a DVD's root menu - its menu title, which dvdnav
     * opens on it; a Blu-ray's pop-up, over the film - a key to the disc,
     * which closes it too.
     */
    fun openDiscMenu() {
        if (finished || !hasDiscMenu) return
        /* Back from Home, no picture yet: the film plays on first. */
        if (pictureOff || pictureAwaited) {
            menuOnceBack = true
            if (!goingToPlay()) togglePause()
            return
        }
        if (!_state.value.inMenu) {
            menuAsked = true
            main.removeCallbacks(menuAskExpired)
            main.postDelayed(menuAskExpired, MENU_ASK_MS)
        }
        if (kind == DiscKind.BLURAY) {
            player.navigate(NAVIGATE_POPUP)
            return
        }
        val menu = menuTitle()
        if (menu >= 0) player.title = menu
    }

    /* A DVD's menus, a title to dvdnav; -1 if there is none. */
    private fun menuTitle(): Int = player.titles?.indexOfFirst { it.isMenu } ?: -1

    /**
     * In a DVD's menu, back to the film where it was left: dvdnav's menu
     * title's first chapter is its "Resume", which does nothing without a
     * film to go back to. Asked once: no longer [PlayerUi.filmBehind], so
     * that a Back key the disc ignores leaves the next time.
     */
    fun resumeFilm() {
        if (finished || kind != DiscKind.DVD_VIDEO || !_state.value.inMenu) return
        askedMenuTitle = -1
        _state.update { it.copy(filmBehind = false) }
        val menu = menuTitle()
        if (menu >= 0 && player.title == menu) {
            Log.d(LASER_TAG, "menu: back to the film")
            player.chapter = DVD_MENU_RESUME
        }
    }

    /**
     * The remote's Menu key: the disc's menu, as its button opens it - but
     * in a DVD's menu, back to the film where it was left, as a DVD player's
     * Menu key does: dvdnav's menu title's first chapter is its "Resume",
     * which does nothing without a film to go back to. Whether the key was
     * used.
     */
    fun menuKey(): Boolean {
        if (finished || !hasDiscMenu) return false
        if (kind == DiscKind.DVD_VIDEO && _state.value.inMenu) {
            resumeFilm()
            return true
        }
        openDiscMenu()
        return true
    }

    /** The picture's shape, from the video track playing: a DVD's menus
     * and its film may differ. */
    private fun refreshAspect() {
        val track = player.getSelectedTrack(IMedia.Track.Type.Video) as? IMedia.VideoTrack ?: return
        if (track.width <= 0 || track.height <= 0) return
        val sar = if (track.sarNum > 0 && track.sarDen > 0) track.sarNum.toFloat() / track.sarDen else 1f
        val aspect = track.width * sar / track.height
        val state = _state.value
        /* A rate libVLC does not know keeps the last one known. */
        val rate = if (track.frameRateNum > 0 && track.frameRateDen > 0)
            track.frameRateNum.toFloat() / track.frameRateDen else state.frameRate
        if (aspect == state.videoAspect && rate == state.frameRate) return
        /* Logged on a change only: a Blu-ray's every stream is an ESAdded. */
        Log.d(LASER_TAG, "video ${track.width}x${track.height} sar ${track.sarNum}:${track.sarDen} " +
              "fps ${track.frameRateNum}/${track.frameRateDen}")
        _state.update { it.copy(videoAspect = aspect, frameRate = rate) }
    }

    /* ---- chapters (video screen) ---------------------------------------- */

    /**
     * Back to the start of the chapter, or to the previous one when at its
     * very start. Never asks libVLC for a chapter before the first or after
     * the last: the vcd access crashes on it.
     */
    fun previousChapter() {
        if (finished) return
        val ui = _state.value
        val chapter = ui.chapters.getOrNull(ui.chapter) ?: return
        if (ui.chapter == 0 || _time.value - chapter.startMs > RESTART_THRESHOLD_MS)
            seekTo(chapter.startMs)
        else goToChapter(ui.chapter - 1)
    }

    fun nextChapter() {
        if (finished) return
        val ui = _state.value
        if (ui.chapter >= 0 && ui.chapter + 1 < ui.chapters.size) goToChapter(ui.chapter + 1)
    }

    /* By its time without a picture, for seekTo() to keep. */
    private fun goToChapter(chapter: Int) {
        if (pictureOff || pictureAwaited) seekTo(_state.value.chapters[chapter].startMs)
        else player.chapter = chapter
    }

    /* ---- playlist (audio screen) ---------------------------------------- */

    /** A track picked in the list: a new round of the order starts from it. */
    fun playItem(index: Int) {
        if (finished) return
        val ui = _state.value
        if (index !in ui.playlist.indices) return
        order.startFrom(index)
        orderStarted = true
        goTo(index)
    }

    /* Plays the playlist's track [index], the order left as it is. */
    private fun goTo(index: Int) {
        if (playlistByChapter) {
            chapterTarget = index
            chapterEnteredMs = -1L
            player.chapter = index
            _state.update { it.copy(current = index) }
        } else {
            playSubItem(index)
        }
    }

    /** Back to the start of the track, or to the one before it in the order
     * when at its very start. */
    fun previousItem() {
        val ui = _state.value
        val previous = order.previous(ui.current)
        if (_time.value - ui.itemStartMs > RESTART_THRESHOLD_MS || previous == null)
            seekTo(ui.itemStartMs)
        else goTo(previous)
    }

    fun nextItem() {
        val ui = _state.value
        val next = order.next(ui.current) ?: return
        order.advance(ui.current)
        goTo(next)
    }

    /** The track "next" goes to: the order's, or the list's first again
     * with repeat; null if none. [ui]: the state shown, for recomposition. */
    fun nextIndex(ui: PlayerUi): Int? = if (ui.current >= 0) order.next(ui.current) else null

    /** The track "previous" goes back to at a track's very start: the one
     * before it in the order; null if none. */
    fun previousIndex(ui: PlayerUi): Int? = order.previous(ui.current)

    /** Whether "next" has a track to go to. */
    fun hasNext(ui: PlayerUi): Boolean = nextIndex(ui) != null

    /** Whether "previous" has a track to go back to, before the current one
     * in the order. */
    fun hasPrevious(ui: PlayerUi): Boolean = previousIndex(ui) != null

    /** Shuffle on or off, and remembered: on, the tracks after the current
     * one are drawn; off, the disc's order goes on from it. */
    fun toggleShuffle() {
        val ui = _state.value
        val on = !ui.shuffle
        order.setShuffle(on, ui.current)
        orderStarted = ui.current >= 0
        app.settings.setShuffle(on)
        _state.update { it.copy(shuffle = on) }
    }

    /** Repeat on or off, and remembered. */
    fun toggleRepeat() {
        val on = !_state.value.repeat
        order.repeat = on
        app.settings.setRepeat(on)
        _state.update { it.copy(repeat = on) }
    }

    /* The playlist's length changed - a CD's tracks listed, a DVD-Audio's
     * chapters read: the order follows. */
    private fun syncOrder() {
        val ui = _state.value
        if (order.resize(ui.playlist.size, ui.current)) orderStarted = ui.current >= 0
    }

    /* With shuffle, the track a playback with nothing chosen starts with:
     * the first of the order's draw, made before any track played. Null
     * without shuffle: the disc's first. */
    private fun firstOfOrder(): Int? =
        if (_state.value.shuffle && !orderStarted) order.next(-1) else null

    /* The first track playing, once known: the order's round starts from it. */
    private fun noteStart(index: Int) {
        if (orderStarted || index < 0) return
        order.startFrom(index)
        orderStarted = true
    }

    /*
     * A DVD-Audio's chapters play one after the other: when playback goes
     * on into the next one by itself, and the order wants another, it goes
     * there - or stops, at the order's end. Not after a chapter LMP asked
     * for and not yet reached, nor after a seek: a chapter entered more
     * than a moment after its start. Nor when the one before was only
     * entered a moment earlier: the time settling after a jump, which can
     * fall back just before the chapter reached, then enter it again.
     */
    private fun followOrder(before: Int, timeMs: Long) {
        val ui = _state.value
        val now = ui.current
        val entered = chapterEnteredMs
        if (now != before || entered < 0) chapterEnteredMs = timeMs
        if (chapterTarget >= 0) {
            if (now == chapterTarget) chapterTarget = -1
            return
        }
        /* The disc starts at its first chapter: with shuffle, the order's
         * first goes in its place. */
        if (!orderStarted && now >= 0) {
            val first = firstOfOrder()
            if (first != null) {
                orderStarted = true
                if (first != now) goTo(first)
                return
            }
        }
        noteStart(now)
        if (before < 0 || now != before + 1 || !ui.playing) return
        val start = ui.chapters.getOrNull(now)?.startMs ?: return
        if (timeMs - start > NATURAL_STEP_MS) return
        val played = start - entered
        val length = start - (ui.chapters.getOrNull(before)?.startMs ?: return)
        if (entered < 0 || played < minOf(NATURAL_STEP_MS, length / 2)) {
            Log.d(LASER_TAG, "track ${before + 1} left after $played ms: not its end")
            return
        }
        val next = order.next(before)
        if (next == null) {
            Log.d(LASER_TAG, "track ${before + 1} was the last of the order")
            player.pause()
            markEnded()
            return
        }
        Log.d(LASER_TAG, "track ${before + 1} ended after $played ms, next ${next + 1}")
        order.advance(before)
        if (next != now) goTo(next)
    }

    /* A DVD-Audio played to its end: again, from the order's next chapter,
     * with repeat or shuffle. False when the order ends there too. */
    private fun restartByChapter(): Boolean {
        if (!playlistByChapter) return false
        val current = _state.value.current
        val next = order.next(current) ?: return false
        order.advance(current)
        pendingChapter = next
        _state.update { it.copy(current = next) }
        main.post {
            if (closing || finished) return@post
            player.play()
        }
        return true
    }

    /* ---- tracks chosen during playback ------------------------------------ */

    /** Applies and saves a new choice of tracks. */
    fun chooseTracks(choice: TrackChoice) {
        if (finished) return
        val previous = _state.value.tracks
        val shown = _state.value.selected
        _state.update { it.copy(tracks = choice) }
        app.resume.saveTrackChoice(request.disc, choice)
        if (choice.audioId != previous.audioId) audioTitle = null
        if (choice.subtitleId != previous.subtitleId || choice.subtitlesOff != previous.subtitlesOff)
            subtitleTitle = null
        /* With the menus, a pick applies to the title playing. */
        if (hasDiscMenu) {
            choiceTitle = player.title
            choiceReached = true
        }
        applyTracks()
        applyChannel()
        /* Shown at once: libVLC applies the change later, and reports it. */
        _state.update {
            it.copy(selected = TrackChoice(choice.audioId ?: shown.audioId, choice.subtitleId,
                                           choice.channel, choice.subtitlesOff))
        }
    }

    /* ---- a data disc's file's tracks ---------------------------------------- */

    /** Plays the file's audio track [id], or its accompanying file's. Not
     * remembered. */
    fun chooseFileAudio(id: String) {
        if (finished || !fileMode) return
        player.selectTrack(id)
        _state.update { it.copy(fileTracks = it.fileTracks?.copy(audioSelected = id)) }
    }

    /** Shows the subtitle track [id], or none if null. Not remembered. */
    fun chooseFileSubtitles(id: String?) {
        if (finished || !fileMode) return
        if (id == null) player.unselectTrackType(IMedia.Track.Type.Text) else player.selectTrack(id)
        _state.update { it.copy(fileTracks = it.fileTracks?.copy(subtitleSelected = id)) }
    }

    /*
     * Adds the next accompanying file as a slave, once the file plays: the
     * tracks appearing then are that slave's. libVLC says of a track neither
     * which file it comes from nor its file's name; its language, an
     * accompanying file's name gives. With none left, the default tracks.
     */
    private fun addNextSlave() {
        if (finished || closing || slaveAwaited != null) return
        val next = slavesToAdd.removeFirstOrNull()
        if (next == null) {
            applyFileDefaults()
            return
        }
        val type = if (next.audio) IMedia.Track.Type.Audio else IMedia.Track.Type.Text
        slaveAwaited = next
        slaveKnown = player.getTracks(type)?.map { it.id }?.toSet().orEmpty()
        val added = player.addSlave(if (next.audio) IMedia.Slave.Type.Audio else IMedia.Slave.Type.Subtitle,
                                    LaserMrl.dataFile(driveFd, next.entry.path).toUri(), false)
        Log.d(LASER_TAG, "${next.entry.name}: added as a slave ($added), language ${next.language}")
        if (!added) {
            slaveAwaited = null
            addNextSlave()
            return
        }
        main.postDelayed(slaveTimeout, SLAVE_TIMEOUT_MS)
    }

    /* A track appeared: the slave awaited's, if of its type and new. A
     * VobSub's .idx brings one per language, an .mka several: they are taken
     * until none comes for a moment. */
    private fun noteSlaveTracks() {
        val slave = slaveAwaited ?: return
        val type = if (slave.audio) IMedia.Track.Type.Audio else IMedia.Track.Type.Text
        val new = player.getTracks(type)?.map { it.id }?.filter { it !in slaveKnown && it !in slaveTracks }
            .orEmpty()
        if (new.isEmpty()) return
        new.forEach { slaveTracks[it] = slave }
        main.removeCallbacks(slaveTimeout)
        main.removeCallbacks(slaveSettled)
        main.postDelayed(slaveSettled, SLAVE_SETTLE_MS)
    }

    /* The file's tracks, then its slaves', and those playing. */
    private fun refreshFileTracks() {
        if (finished) return
        fun tracksOf(type: Int): List<FileTrack> {
            val tracks = player.getTracks(type).orEmpty()
            val own = tracks.filter { it.id !in slaveTracks }.map { track ->
                FileTrack(track.id, track.language?.takeIf { it.isNotBlank() && it != "und" },
                          track.description?.takeIf { it.isNotBlank() })
            }
            /* A slave's tracks with its file's language, as LMP read it in
             * its name: libVLC's subtitle demuxer takes for a language
             * whatever the name ends with - "XviD-RiVER". A VobSub's and an
             * audio file's tracks keep theirs when it is one. */
            val slaves = tracks.filter { it.id in slaveTracks }.map { track ->
                val slave = slaveTracks.getValue(track.id)
                val own = track.language?.takeIf { it.isNotBlank() && it != "und" }
                    ?.takeIf { !slave.textSubtitles && languageCode(it) != null }
                FileTrack(track.id, own ?: slave.language,
                          track.description?.takeIf { it.isNotBlank() })
            }
            return own + slaves
        }
        val audio = tracksOf(IMedia.Track.Type.Audio)
        val subtitles = tracksOf(IMedia.Track.Type.Text)
        _state.update {
            it.copy(fileTracks = FileTracks(audio, subtitles,
                player.getSelectedTrack(IMedia.Track.Type.Audio)?.id,
                player.getSelectedTrack(IMedia.Track.Type.Text)?.id))
        }
    }

    /* The audio language the options want for a data disc's file: the
     * interface's, or one chosen; null for the file's own default, which
     * "original" is - a file has no film to tell its original language. */
    private fun fileAudioLanguage(): String? = when (val audio = app.settings.playback.value.audio) {
        TrackPref.ORIGINAL -> null
        TrackPref.INTERFACE -> interfaceLocale().language.takeIf { it.isNotEmpty() }
        else -> audio
    }

    /*
     * A data disc's file's tracks at start, every slave added, once: the
     * options' languages, as for a disc (defaultTracks()), else the file's
     * own defaults, which libVLC took. An accompanying file before the
     * file's own track of a language. Subtitles: an accompanying file is
     * shown at start in the language wanted, or, subtitles being wanted,
     * when it is the only one and names no language - it is there to be
     * shown. None when the options want none.
     */
    private fun applyFileDefaults() {
        if (fileDefaultsApplied || finished) return
        fileDefaultsApplied = true
        refreshFileTracks()
        val tracks = _state.value.fileTracks ?: return
        val defaults = app.settings.playback.value
        val ui = interfaceLocale().language

        fileAudioLanguage()?.let { lang ->
            val wanted = tracks.audio.filter { it.language?.let { l -> sameLanguage(l, lang) } == true }
                .minByOrNull { if (it.id in slaveTracks) 0 else 1 }
            if (wanted != null && wanted.id != tracks.audioSelected) chooseFileAudio(wanted.id)
        }
        val audio = _state.value.fileTracks?.let { t -> t.audio.firstOrNull { it.id == t.audioSelected } }

        val language = when (defaults.subtitles) {
            TrackPref.NONE -> null
            TrackPref.INTERFACE -> ui
            else -> defaults.subtitles
        }?.takeUnless {
            defaults.noSubtitlesInInterfaceLanguage &&
                audio?.language?.let { l -> sameLanguage(l, ui) } == true
        }
        val external = tracks.subtitles.filter { it.id in slaveTracks }
        val subtitle = language?.let { lang ->
            tracks.subtitles.filter { it.language?.let { l -> sameLanguage(l, lang) } == true }
                .minByOrNull { if (it.id in slaveTracks) 0 else 1 }
                ?: external.singleOrNull()?.takeIf { it.language == null }
        }
        when {
            subtitle != null -> if (subtitle.id != tracks.subtitleSelected) chooseFileSubtitles(subtitle.id)
            /* No subtitles wanted: none, whatever the file marks. */
            language == null && tracks.subtitleSelected != null -> chooseFileSubtitles(null)
        }
        Log.d(LASER_TAG, "file tracks: audio ${_state.value.fileTracks?.audioSelected}, " +
              "subtitles ${_state.value.fileTracks?.subtitleSelected}")
    }

    /* ---- lifetime ---------------------------------------------------------- */

    /**
     * Saves where playback is and stops it; the drive is let go once
     * libVLC has stopped. Idempotent.
     *
     * The stop runs on a thread of its own: libvlcjni's stop() waits for
     * libVLC to have stopped, and libVLC waits for the read in progress - as
     * long as a drive spinning up takes, tens of seconds. The player is
     * released once it returns, never while it waits.
     *
     * [onStopped] is called once libVLC has stopped, or after
     * STOP_WAIT_MS at the latest: the screen is left then, and not before -
     * leaving it destroys the video's surface, which the video output may
     * still be drawing into (a debug build of libVLC aborts on the GL error).
     * The first call's is the one kept.
     */
    fun close(onStopped: () -> Unit = {}) {
        if (closing) return
        closing = true
        endWait()
        stoppedCallback = onStopped
        if (!mediaSet) {
            finish()
            notifyStopped()
            return
        }
        saveResumePoint()
        /* The tracks that played are the disc's tracks next time, and what
         * the disc screen shows. */
        if (started && !_state.value.inMenu && kind.isFilm) {
            app.resume.saveTrackChoice(request.disc, _state.value.selected)
            Log.d(LASER_TAG, "tracks saved: ${_state.value.selected}")
        }
        /* Should libVLC take long - a drive stuck mid-read - the screen is
         * left anyway. */
        main.postDelayed(::notifyStopped, STOP_WAIT_MS)
        Thread({
            player.stop()
            main.post {
                finish()
                notifyStopped()
            }
        }, "PlayerStop").start()
    }

    private var stoppedCallback: (() -> Unit)? = null

    private fun notifyStopped() {
        val callback = stoppedCallback ?: return
        stoppedCallback = null
        callback()
    }

    /** The drive's eject button: stops as [close] does, then opens the tray. */
    fun closeAndEject(onStopped: () -> Unit = {}) {
        ejectWhenStopped = true
        close(onStopped)
    }

    private fun onEvent(event: MediaPlayer.Event) {
        when (event.type) {
            MediaPlayer.Event.Playing -> {
                pausedSince = -1L
                switching = false
                playedOnce = true
                if (pendingChapter >= 0) {
                    chapterTarget = pendingChapter
                    player.chapter = pendingChapter
                    pendingChapter = -1
                }
                _state.update { it.copy(playing = true, starting = false) }
                keepAwake(true)
                selectEpisode()
                applyResume()
                noteVersion()
                refreshMenuState()
                refreshChapters()
                applyChannel()
                refreshSelected()
                if (fileMode && !slavesStarted) {
                    slavesStarted = true
                    addNextSlave()
                }
                /* Held, or left, before it played. */
                if (held || pauseOnceStarted || inBackground && !audio) player.pause()
                else {
                    showPicture()
                    takeFocus()
                }
                pauseOnceStarted = false
            }
            MediaPlayer.Event.Paused -> {
                pausedSince = SystemClock.elapsedRealtime()
                _state.update { it.copy(playing = false) }
                keepAwake(false)
                /* Left as it started: no picture comes until it plays. */
                endWait()
            }
            MediaPlayer.Event.TimeChanged -> {
                if (leftTitle()) return
                refreshChaptersOfTitle()
                /* A seek is to come: its time is shown already. */
                if (seekOnceBack == null) onTime(event.timeChanged)
                applyPendingResume()
                /* The video track's size may be known only once its first
                 * pictures are decoded - after the events above. */
                if (_state.value.videoAspect == 0f) refreshAspect()
            }
            MediaPlayer.Event.LengthChanged -> {
                Log.d(LASER_TAG, "length ${event.lengthChanged} ms")
                _state.update { it.copy(lengthMs = event.lengthChanged) }
                /* A new title (DVD) has new chapters. */
                refreshChapters()
                noteVersion()
            }
            MediaPlayer.Event.ESAdded, MediaPlayer.Event.ESSelected -> {
                /* A data disc's file: its tracks, and its slaves'. */
                if (fileMode) {
                    if (event.type == MediaPlayer.Event.ESAdded) noteSlaveTracks()
                    refreshFileTracks()
                    refreshAspect()
                    return
                }
                if (!tracksChanged) {
                    tracksChanged = true
                    main.post(::onTracksChanged)
                }
            }
            MediaPlayer.Event.ESDeleted -> if (fileMode) refreshFileTracks()
            /* The video output is up: the picture's size is known, and the
             * wait is over. */
            MediaPlayer.Event.Vout -> {
                refreshAspect()
                if (event.voutCount > 0) {
                    endWait(firstPicture = true)
                    pictureBack()
                }
            }
            MediaPlayer.Event.EndReached -> {
                /* Changing tracks stops the previous one, and libvlcjni reports
                 * stopping (close()) as EndReached: not an end, and the resume
                 * point close() saved must stay. */
                if (switching || closing) return
                if (playNextSubItem()) return
                if (restartByChapter()) return
                markEnded()
            }
            MediaPlayer.Event.EncounteredError -> {
                endWait()
                /* A protected Blu-ray failing before it plays: libaacs
                 * found no keys for it - libaacs itself was checked before
                 * the playback, the key file too. */
                val aacs = !playedOnce && kind == DiscKind.BLURAY && request.disc.aacs != false
                _state.update {
                    it.copy(playing = false, starting = false, error = true, aacsError = aacs)
                }
                keepAwake(false)
            }
            MediaPlayer.Event.Stopped -> _state.update { it.copy(playing = false) }
        }
    }

    /* A track was added or selected, and onTracksChanged() is to come. */
    private var tracksChanged = false

    /* The tracks changed. A title has dozens on a Blu-ray, each announced
     * when added, then when selected: posted by the first of them, this runs
     * once for those already waiting behind it, not for each. */
    private fun onTracksChanged() {
        tracksChanged = false
        if (finished || leftTitle()) return
        /* A DVD title change shows as new ES: the menu may have gone, and
         * the chapters are the new title's. */
        refreshChaptersOfTitle()
        refreshMenuState()
        applyTracks()
        applyChannel()
        refreshSelected()
        refreshAspect()
    }

    /* Played to the end: nothing to resume - in the version played either.
     * A data disc is never resumed. */
    private fun markEnded() {
        if (kind != DiscKind.DATA) {
            app.resume.savePoint(request.disc, ResumePoint(-1, 0, 0))
            playedVersion?.let { app.resume.savePoint(request.disc, ResumePoint(-1, 0, 0), it) }
        }
        endWait()
        _state.update { it.copy(playing = false, starting = false, ended = true) }
    }

    /**
     * Whether playback has left [titleToPlay], once reached: then it is
     * played to its end, as EndReached would say - the screen leaves, and
     * stops libVLC before the next title has played more than a moment.
     */
    private fun leftTitle(): Boolean {
        if (titleToPlay < 0 || finished || closing) return false
        if (_state.value.ended) return true
        val title = player.title
        if (title == titleToPlay) {
            titleReached = true
            return false
        }
        if (!titleReached || title < 0) return false
        Log.d(LASER_TAG, "title $titleToPlay played, not going on to title $title")
        player.pause()
        markEnded()
        return true
    }

    /* The Blu-ray episode was selected. */
    private var episodeSelected = false

    /**
     * A Blu-ray's episode, without the menus: selected once playback has
     * started. The MRL's "#title" cannot - VLC applies one from title 1 on,
     * and the first episode may be title 0 - and the bluray demuxer starts
     * with the disc's main title. A resumed episode is selected by
     * applyResume().
     */
    private fun selectEpisode() {
        if (episodeSelected || kind != DiscKind.BLURAY || titleToPlay < 0) return
        episodeSelected = true
        if (request.resume?.title == titleToPlay) return
        if (player.title != titleToPlay) player.title = titleToPlay
    }

    private fun finish() {
        if (finished) return
        finished = true
        main.removeCallbacksAndMessages(null)
        player.setEventListener(null)
        player.detachViews()
        layout = null
        player.release()
        subItems?.forEach { it.release() }
        subItems = null
        focus.abandon()
        keepAwake(false)
        if (driveTaken) {
            headphones.stop()
            if (audio) app.drives.setAudioPlaying(false)
        }
        /* libVLC has stopped: all it wrote is there. */
        val before = cacheBefore
        if (before != null && pictured) {
            val disc = request.disc
            Thread({ caches.record(disc, before) }, "PlaybackCaches").start()
        }
        if (driveTaken) app.drives.endPlayback(deviceName, eject = ejectWhenStopped)
    }

    /* ---- the drive's speed ---------------------------------------------- */

    /**
     * The speed asked of the drive, when the options limit it: laser.c and
     * cdrom.c ask the drive for it as playback opens it, and give the drive
     * its own speed back when it closes. A CD at 4x, a DVD or a Blu-ray at
     * 2x: more than playing them takes, with room for a seek and for the
     * drive's retries. Classifying a disc reads at the drive's own speed.
     */
    private val speedOption: String? =
        if (!app.settings.playback.value.limitSpeed) null
        else when (kind) {
            DiscKind.CD_AUDIO, DiscKind.VIDEO_CD -> ":laser-speed=$CD_SPEED"
            DiscKind.DVD_VIDEO, DiscKind.DVD_AUDIO, DiscKind.BLURAY -> ":laser-speed=$FILM_SPEED"
            /* Not a data disc's: a file's bit rate is anyone's guess, a
             * CD's 4x short of many a video. */
            DiscKind.DATA -> null
        }

    /* ---- the wait for the first picture ---------------------------------- */

    /*
     * Once playback has gone [WAIT_DELAY_MS] without a picture, the screen
     * says what it waits for (PlayerUi.waiting), until the first picture.
     * What is slow after it - a DVD's keys cracked as its menu leads into the
     * film - is not said.
     *
     * Whether the drive is finding sectors it cannot read, the count of such
     * blocks the drive's polls take says (DriveRepository.unreadable): rising,
     * it is. The caches this playback may fill (PlaybackCaches) are noted
     * too, for the disc screen's warnings: recorded once it has played.
     */
    private val caches = PlaybackCaches(app, app.resume)
    /* The cache this playback may fill, as it was before; null if none. */
    private var cacheBefore: PlaybackCaches.Snapshot? = null
    /* The disc's blocks found not to read when playback started - by its
     * classification, or an earlier playback; null until a poll says. */
    private var unreadableAtStart: Int? = null
    private var unreadableSeen = false
    private var waitOver = false
    /* The first picture came: what this playback added to the cache is
     * then what the disc needs, not what was begun and given up. */
    private var pictured = false

    /** Before libVLC starts: the cache as it is. */
    private fun prepareWait() {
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
            if (waitOver) return
            val count = app.drives.unreadable.value[deviceName]
            val start = unreadableAtStart
            if (start == null) unreadableAtStart = count
            else if (count != null && count > start) unreadableSeen = true
            val wait = if (unreadableSeen) Wait.UNREADABLE else Wait.LOADING
            /* The drive waking before a resume says so first. */
            if (!waking && _state.value.waiting != wait) _state.update { it.copy(waiting = wait) }
            main.postDelayed(this, WAIT_WATCH_MS)
        }
    }

    /** The first picture came, or playback ended without one. */
    private fun endWait(firstPicture: Boolean = false) {
        if (waitOver) return
        waitOver = true
        pictured = firstPicture
        main.removeCallbacks(waitWatch)
        if (_state.value.waiting != null) _state.update { it.copy(waiting = null) }
    }

    /* ---- chapters ---------------------------------------------------------- */

    /* The title the chapters are of; -1 before any. */
    private var chaptersTitle = -1

    /**
     * The chapters again if the title changed since they were read: a title
     * change brings no LengthChanged when the new title is as long as the
     * old one - dvdread opening on the first title, then going to the main
     * title, as long as the decoys before it on a protected disc.
     */
    private fun refreshChaptersOfTitle() {
        if (chaptersTitle >= 0 && player.title != chaptersTitle) refreshChapters()
    }

    private fun refreshChapters() {
        chaptersTitle = player.title
        val chapters = player.getChapters(-1)
            ?.map { ChapterMark(it.timeOffset, it.duration, it.name?.takeIf(String::isNotBlank)) }
            .orEmpty()
        _state.update { ui ->
            /* The names are those of the first title's tracks, which the
             * lookup knows - one per chapter unless the title has track
             * points, which are chapters too. */
            val playlist = when {
                !playlistByChapter || chapters.isEmpty() -> ui.playlist
                player.title <= 0 && chapters.size == request.disc.dvdaTracks.size ->
                    namedPlaylist(chapters.map { it.durationMs })
                else -> chapters.map { PlaylistItem(null, it.durationMs) }
            }
            ui.copy(chapters = chapters, chapter = chapterAt(chapters, _time.value),
                    playlist = playlist,
                    current = if (playlistByChapter) chapterAt(chapters, _time.value) else ui.current)
        }
        syncOrder()
    }

    private fun onTime(timeMs: Long) {
        val before = _state.value.current
        _time.value = timeMs
        _state.update { ui ->
            val chapter = chapterAt(ui.chapters, timeMs)
            ui.copy(chapter = chapter,
                    current = if (playlistByChapter) chapter else ui.current)
        }
        if (playlistByChapter) followOrder(before, timeMs)
    }

    private fun chapterAt(chapters: List<ChapterMark>, timeMs: Long): Int =
        chapters.indexOfLast { it.startMs <= timeMs }

    /* ---- subitems (audio CD tracks) -------------------------------------- */

    /**
     * On EndReached: the CD's directory has listed its tracks, which start
     * playing; or a track ended, and the next one starts. False when there is
     * nothing more to play.
     */
    private fun playNextSubItem(): Boolean {
        val items = subItems
        if (items == null) {
            val media = player.media ?: return false
            val list = media.subItems()
            val found = (0 until list.count).mapNotNull { list.getMediaAt(it) }
            list.release()
            media.release()
            if (found.isEmpty()) return false
            /* Each track opens the drive again, with its own options. */
            speedOption?.let { option -> found.forEach { it.addOption(option) } }
            subItems = found
            _state.update { ui ->
                ui.copy(playlist = namedPlaylist(found.map { it.duration.coerceAtLeast(0) }))
            }
            syncOrder()
            /* The first track, or with shuffle, the first of the order's
             * draw. */
            playSubItem(firstOfOrder()?.takeIf { it in found.indices } ?: 0)
            return true
        }
        /* The order's next track, the list's first again with repeat. */
        val current = _state.value.current
        val next = order.next(current)?.takeIf { it in items.indices } ?: return false
        order.advance(current)
        playSubItem(next)
        return true
    }

    /** The CD's or the DVD-Audio's tracks, named from the disc lookup. A
     * track whose artist is not the album's (a compilation) shows it after
     * the title. */
    private fun namedPlaylist(lengthsMs: List<Long>): List<PlaylistItem> {
        val names = request.disc.album?.tracks
        return lengthsMs.mapIndexed { i, length ->
            val track = names?.getOrNull(i)
            val title = track?.title?.let { t -> track.artist?.let { "$t · $it" } ?: t }
            PlaylistItem(title, length)
        }
    }

    /** A data disc's files, named. */
    private fun filesPlaylist(): List<PlaylistItem> =
        request.files.map { PlaylistItem(it.name, 0) }

    /** Plays the CD's track [index]. The media is changed from a posted
     * message, never from within an event. */
    private fun playSubItem(index: Int) {
        val media = subItems?.getOrNull(index) ?: return
        switching = true
        noteStart(index)
        _time.value = 0
        _state.update { it.copy(current = index, lengthMs = 0) }
        main.post {
            if (closing || finished) return@post
            player.media = media
            player.play()
        }
    }

    /* ---- resume ---------------------------------------------------------- */

    private fun applyResume() {
        if (resumeApplied) return
        val point = request.resume
        if (point == null) {
            /* The version chosen started from the MRL: see start(). */
            resumeApplied = true
            return
        }
        resumeApplied = true
        if (point.title >= 0) {
            player.title = point.title
        } else if (kind == DiscKind.BLURAY && point.lengthMs > 0) {
            /* A point saved during a Blu-ray's menus: the film's playlist,
             * found by its length - see saveResumePoint(). */
            titleOfLength(point.lengthMs)?.takeIf { it != player.title }?.let { player.title = it }
        }
        /* A DVD resumed with its menus: the menus are skipped, and the
         * choice applies to that title. */
        if (hasDiscMenu && point.title >= 0) {
            choiceTitle = point.title
            choiceReached = false
        }
        Log.d(LASER_TAG, "resume: title ${point.title} at ${point.timeMs} ms")
        /* With the menus, a DVD plays through libdvdnav, where a title change
         * only moves its virtual machine: a time seek before the title's
         * first block is read fails, and playback with it. The time is set
         * once the title plays. */
        if (hasDiscMenu && kind == DiscKind.DVD_VIDEO && point.title >= 0 &&
            point.title != player.title) {
            pendingResumeMs = point.timeMs
            pendingResumeTitle = point.title
        } else {
            player.time = point.timeMs
        }
    }

    private fun applyPendingResume() {
        val timeMs = pendingResumeMs ?: return
        if (player.title != pendingResumeTitle) return
        pendingResumeMs = null
        player.time = timeMs
    }

    private fun saveResumePoint() {
        /* Audio - a CD, a DVD's audio part - is not resumed; nor does the
         * audio part replace the point of the DVD's video part. Nor is a
         * data disc. */
        if (kind.isAudio || kind == DiscKind.DATA) return
        if (_state.value.ended || _state.value.inMenu) {
            Log.d(LASER_TAG, "no resume point: " + if (_state.value.ended) "ended" else "in a menu")
            return
        }
        /* The time last shown, which libVLC's TimeChanged gives from what has
         * been played. getTime() is the demuxer's position instead, ahead of
         * it by all that is buffered: on a Blu-ray, some ten seconds. */
        val time = _time.value.takeIf { it > 0 } ?: player.time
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
    private fun versionOf(title: Int): Int? {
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

    private fun noteVersion() {
        versionOf(player.title)?.let { playedVersion = it }
    }

    /* ---- menus ----------------------------------------------------------- */

    /* The menu asked for over the film - a Blu-ray's pop-up, a DVD's root
     * menu - not shown yet: for MENU_ASK_MS at most, a disc may ignore the
     * key. Then the title it shows in, while it shows a menu; -1 otherwise. */
    private var menuAsked = false
    private var askedMenuTitle = -1
    private val menuAskExpired = Runnable { menuAsked = false }

    private fun refreshMenuState() {
        val titles = player.titles
        val current = player.title
        val inMenu = titles?.getOrNull(current)?.isMenu == true
        val wasInMenu = _state.value.inMenu
        if (inMenu && menuAsked) {
            menuAsked = false
            main.removeCallbacks(menuAskExpired)
            askedMenuTitle = current
        }
        if (!inMenu || current != askedMenuTitle) askedMenuTitle = -1
        val asked = askedMenuTitle >= 0
        _state.update { it.copy(inMenu = inMenu, popup = asked && kind == DiscKind.BLURAY,
                                filmBehind = asked && kind == DiscKind.DVD_VIDEO) }
        if (hasDiscMenu && choiceTitle != null) {
            if (current == choiceTitle && !inMenu) choiceReached = true
            /* A menu after it: from then on, the menus decide. */
            else if (inMenu && choiceReached) choiceTitle = null
        }
        /* A Blu-ray menu closing over its film: the tracks shown are the
         * ones the film plays now. */
        if (wasInMenu && !inMenu && kind == DiscKind.BLURAY) refreshSelected()
    }

    /*
     * A Blu-ray with its menus: VLC's bluray module (patched) marks the
     * title playing as a menu while a menu is on screen - a BD-J disc shows
     * its menus in ordinary titles, and pop-up menus over the film. No
     * libVLC event says so (libvlcjni has none for a new title list): the
     * title is looked at twice a second.
     */
    private val menuWatch = object : Runnable {
        override fun run() {
            refreshMenuState()
            main.postDelayed(this, MENU_WATCH_MS)
        }
    }

    /* ---- tracks ---------------------------------------------------------- */

    /**
     * VCD: one channel on both speakers. Set again whenever the audio
     * starts, since the audio output may reset its stereo mode for a new
     * stream.
     */
    private fun applyChannel() {
        if (kind != DiscKind.VIDEO_CD) return
        val mode = when (_state.value.tracks.channel) {
            AudioChannel.STEREO -> MediaPlayer.StereoMode.Stereo
            AudioChannel.LEFT -> MediaPlayer.StereoMode.Left
            AudioChannel.RIGHT -> MediaPlayer.StereoMode.Right
        }
        val current = player.stereoMode
        /* Stereo: only undo a channel set before, leave the default alone. */
        if (mode == MediaPlayer.StereoMode.Stereo &&
            current != MediaPlayer.StereoMode.Left && current != MediaPlayer.StereoMode.Right)
            return
        if (current != mode) player.stereoMode = mode
    }

    /* The disc's tracks: id and language. */
    private val audioLanguages = request.disc.audioTracks.map { it.id to it.language }
    private val subtitleLanguages = request.disc.subtitleTracks.map { it.id to it.language }

    /**
     * Selects the tracks chosen, in every title played without the menus;
     * with them, only in [choiceTitle].
     * Retried on each new ES until the track is there: a DVD demuxer creates
     * a subtitle ES only when its first packet arrives.
     *
     * On a Blu-ray the choice is a PID, which the bluray demuxer uses as the
     * ES id: the libVLC track id ends with it. On a DVD it is the logical
     * stream number, which the demuxers do not expose: the track is found by
     * language, the n-th track of that language on the disc being the n-th
     * of that language in libVLC's list.
     */
    private fun applyTracks() {
        if (_state.value.inMenu) return
        val title = player.title
        if (hasDiscMenu && title != choiceTitle) return
        val choice = _state.value.tracks

        val audioId = choice.audioId
        if (audioId != null && audioTitle != title &&
            selectTrack(IMedia.Track.Type.Audio, audioId, audioLanguages, title, "audio"))
            audioTitle = title

        val subtitleId = choice.subtitleId
        /* "None": off, whatever libVLC or the disc turned on. */
        if (subtitleId == null && choice.subtitlesOff && subtitleTitle != title) {
            player.unselectTrackType(IMedia.Track.Type.Text)
            subtitleTitle = title
        }
        if (subtitleId != null && subtitleTitle != title &&
            selectTrack(IMedia.Track.Type.Text, subtitleId, subtitleLanguages, title, "subtitles"))
            subtitleTitle = title
    }

    /**
     * Plays the disc's track [id] of [type], one of [discTracks] (id,
     * language), in [title]: the n-th track of its language, as the disc
     * lists them. True once done - or if the disc has no such track; false
     * if libVLC does not list it, yet.
     */
    private fun selectTrack(type: Int, id: Int, discTracks: List<Pair<Int, String>>,
                            title: Int, what: String): Boolean {
        val language = discTracks.firstOrNull { it.first == id }?.second ?: return true
        val ordinal = discTracks.takeWhile { it.first != id }.count { sameLanguage(it.second, language) }
        val tracks = player.getTracks(type)
        val track = tracks?.let { matchTrack(it, id, language, ordinal) }
        if (track == null) {
            Log.d(LASER_TAG, "title $title: $what $language not among " +
                  tracks?.joinToString { "${it.id}(${it.language})" })
            return false
        }
        Log.d(LASER_TAG, "title $title: $what $language -> ${track.id}")
        player.selectTrack(track.id)
        return true
    }

    /** What libVLC plays, as the disc's track ids, for the controls. */
    private fun refreshSelected() {
        /* The disc's lists are the film's: a DVD-Video or a Blu-ray. */
        if (!kind.isFilm) return
        if (_state.value.inMenu || finished) return
        if (audioLanguages.isEmpty() && subtitleLanguages.isEmpty()) return
        val audio = player.getSelectedTrack(IMedia.Track.Type.Audio)?.let { track ->
            discTrackOf(track, IMedia.Track.Type.Audio, audioLanguages)
        }
        val subtitle = player.getSelectedTrack(IMedia.Track.Type.Text)?.let { track ->
            discTrackOf(track, IMedia.Track.Type.Text, subtitleLanguages)
        }
        _state.update {
            it.copy(selected = TrackChoice(audio, subtitle, it.tracks.channel, subtitlesOff = subtitle == null))
        }
    }

    /**
     * The disc's track id for a libVLC track - the reverse of [matchTrack]:
     * on a Blu-ray the PID ends the ES id; on a DVD, the n-th track of a
     * language is the disc's n-th of that language. Null if none matches.
     */
    private fun discTrackOf(track: IMedia.Track, type: Int, discTracks: List<Pair<Int, String>>): Int? {
        if (kind == DiscKind.BLURAY)
            return discTracks.firstOrNull { track.id.endsWith("/${it.first}") }?.first
        val language = track.language.orEmpty()
        if (language.isEmpty()) return null
        val ordinal = player.getTracks(type)
            ?.filter { sameLanguage(it.language.orEmpty(), language) }
            ?.indexOfFirst { it.id == track.id }
            ?.takeIf { it >= 0 } ?: return null
        return discTracks.filter { sameLanguage(it.second, language) }.getOrNull(ordinal)?.first
    }

    private fun matchTrack(tracks: Array<IMedia.Track>, id: Int, language: String,
                           ordinal: Int): IMedia.Track? =
        if (kind == DiscKind.BLURAY)
            tracks.firstOrNull { it.id.endsWith("/$id") }
        else
            tracks.filter { sameLanguage(it.language.orEmpty(), language) }
                .let { it.getOrNull(ordinal) ?: it.firstOrNull() }

    private companion object {
        const val MENU_WATCH_MS = 500L
        /* libvlc_navigate_popup: libvlcjni's Navigate has no constant for it. */
        const val NAVIGATE_POPUP = 5
        /* The chapter of dvdnav's menu title that resumes the film. */
        const val DVD_MENU_RESUME = 0
        /* A menu asked for over the film shows within this, or not at all. */
        const val MENU_ASK_MS = 2_000L
        /* A DVD-Audio chapter entered by playback going on, not by a seek:
         * this soon after its start. */
        const val NATURAL_STEP_MS = 1_500L
        const val STOP_WAIT_MS = 3_000L
        /* An accompanying file's tracks: the first within this, the others
         * this soon after each other. */
        const val SLAVE_TIMEOUT_MS = 5_000L
        const val SLAVE_SETTLE_MS = 300L
        const val LENGTH_TOLERANCE_MS = 1_000L
        const val WAIT_DELAY_MS = 1_000L
        const val WAIT_WATCH_MS = 500L
        /* A pause after which the drive is woken before playing on: liblaser
         * starts the disc after as long without a read. */
        const val WAKE_AFTER_PAUSE_MS = 20_000L
        /* Times the medium's nominal speed - see speedOption. */
        const val CD_SPEED = 4
        const val FILM_SPEED = 2
        /* libVLC's volume, in percent, under a notification's sound. */
        const val DUCKED_VOLUME = 30
        const val FULL_VOLUME = 100
        const val FOCUS_TRIES = 4
        const val FOCUS_RETRY_MS = 500L
    }
}

/** Previous: past this, back to the start of the track or chapter. */
const val RESTART_THRESHOLD_MS = 3_000L

enum class NavAction { UP, DOWN, LEFT, RIGHT, ACTIVATE }
