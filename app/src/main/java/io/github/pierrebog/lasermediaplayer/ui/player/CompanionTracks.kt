package io.github.pierrebog.lasermediaplayer.ui.player

import android.os.Handler
import android.util.Log
import androidx.core.net.toUri
import io.github.pierrebog.lasermediaplayer.LASER_TAG
import io.github.pierrebog.lasermediaplayer.LaserApp
import io.github.pierrebog.lasermediaplayer.disc.CompanionFile
import io.github.pierrebog.lasermediaplayer.disc.LaserMrl
import io.github.pierrebog.lasermediaplayer.settings.TrackPref
import io.github.pierrebog.lasermediaplayer.settings.interfaceLocale
import io.github.pierrebog.lasermediaplayer.settings.languageCode
import io.github.pierrebog.lasermediaplayer.settings.sameLanguage
import io.github.pierrebog.lasermediaplayer.ui.home.PlaybackRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia

/** The audio language the options want for a data disc's file: the
 * interface's, or one chosen; null for the file's own default, which
 * "original" is - a file has no film to tell its original language. */
internal fun fileAudioLanguage(app: LaserApp): String? = when (val audio = app.settings.playback.value.audio) {
    TrackPref.ORIGINAL -> null
    TrackPref.INTERFACE -> interfaceLocale().language.takeIf { it.isNotEmpty() }
    else -> audio
}

/**
 * The tracks of a data disc's video file, or disc image, and of the files
 * accompanying it - [PlayerUi.fileTracks]. [PlayerController] tells it when
 * the file plays, and when libVLC's tracks change.
 *
 * Nothing chosen here is remembered: the disc is a data disc.
 *
 * On the main thread, as [PlayerController].
 *
 * @param stopping whether playback is being stopped, or has been
 */
internal class CompanionTracks(
    private val app: LaserApp,
    request: PlaybackRequest,
    private val player: MediaPlayer,
    private val main: Handler,
    private val state: MutableStateFlow<PlayerUi>,
    private val driveFd: () -> Int,
    private val stopping: () -> Boolean,
) {
    /* The accompanying files still to add, one at a time: the tracks a
     * slave brings are told from the file's by appearing after it is added. */
    private val slavesToAdd = ArrayDeque(request.companions)
    private var slaveAwaited: CompanionFile? = null
    private var started = false
    /* The tracks of the slave's type listed before it was added. */
    private var slaveKnown: Set<String> = emptySet()
    /* The slaves' tracks, by libVLC id. */
    private val slaveTracks = HashMap<String, CompanionFile>()
    /* The default tracks are chosen once, every slave added. */
    private var defaultsApplied = false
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

    /** Plays the file's audio track [id], or its accompanying file's. */
    fun chooseAudio(id: String) {
        player.selectTrack(id)
        state.update { it.copy(fileTracks = it.fileTracks?.copy(audioSelected = id)) }
    }

    /** Shows the subtitle track [id], or none if null. */
    fun chooseSubtitles(id: String?) {
        if (id == null) player.unselectTrackType(IMedia.Track.Type.Text) else player.selectTrack(id)
        state.update { it.copy(fileTracks = it.fileTracks?.copy(subtitleSelected = id)) }
    }

    /** The file plays: its accompanying files are added, once. */
    fun start() {
        if (started) return
        started = true
        addNextSlave()
    }

    /*
     * Adds the next accompanying file as a slave, once the file plays: the
     * tracks appearing then are that slave's. libVLC says of a track neither
     * which file it comes from nor its file's name; its language, an
     * accompanying file's name gives. With none left, the default tracks.
     */
    private fun addNextSlave() {
        if (stopping() || slaveAwaited != null) return
        val next = slavesToAdd.removeFirstOrNull()
        if (next == null) {
            applyDefaults()
            return
        }
        val type = if (next.audio) IMedia.Track.Type.Audio else IMedia.Track.Type.Text
        slaveAwaited = next
        slaveKnown = player.getTracks(type)?.map { it.id }?.toSet().orEmpty()
        val added = player.addSlave(if (next.audio) IMedia.Slave.Type.Audio else IMedia.Slave.Type.Subtitle,
                                    LaserMrl.dataFile(driveFd(), next.entry.path).toUri(), false)
        Log.d(LASER_TAG, "${next.entry.name}: added as a slave ($added), language ${next.language}")
        if (!added) {
            slaveAwaited = null
            addNextSlave()
            return
        }
        main.postDelayed(slaveTimeout, SLAVE_TIMEOUT_MS)
    }

    /** A track appeared: the slave awaited's, if of its type and new. A
     * VobSub's .idx brings one per language, an .mka several: they are taken
     * until none comes for a moment. */
    fun noteAdded() {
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

    /** The file's tracks, then its slaves', and those playing. */
    fun refresh() {
        if (stopping()) return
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
        state.update {
            it.copy(fileTracks = FileTracks(audio, subtitles,
                player.getSelectedTrack(IMedia.Track.Type.Audio)?.id,
                player.getSelectedTrack(IMedia.Track.Type.Text)?.id))
        }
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
    private fun applyDefaults() {
        if (defaultsApplied || stopping()) return
        defaultsApplied = true
        refresh()
        val tracks = state.value.fileTracks ?: return
        val defaults = app.settings.playback.value
        val ui = interfaceLocale().language

        fileAudioLanguage(app)?.let { lang ->
            val wanted = tracks.audio.filter { it.language?.let { l -> sameLanguage(l, lang) } == true }
                .minByOrNull { if (it.id in slaveTracks) 0 else 1 }
            if (wanted != null && wanted.id != tracks.audioSelected) chooseAudio(wanted.id)
        }
        val audio = state.value.fileTracks?.let { t -> t.audio.firstOrNull { it.id == t.audioSelected } }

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
            subtitle != null -> if (subtitle.id != tracks.subtitleSelected) chooseSubtitles(subtitle.id)
            /* No subtitles wanted: none, whatever the file marks. */
            language == null && tracks.subtitleSelected != null -> chooseSubtitles(null)
        }
        Log.d(LASER_TAG, "file tracks: audio ${state.value.fileTracks?.audioSelected}, " +
              "subtitles ${state.value.fileTracks?.subtitleSelected}")
    }

    private companion object {
        /* An accompanying file's tracks: the first within this, the others
         * this soon after each other. */
        const val SLAVE_TIMEOUT_MS = 5_000L
        const val SLAVE_SETTLE_MS = 300L
    }
}
