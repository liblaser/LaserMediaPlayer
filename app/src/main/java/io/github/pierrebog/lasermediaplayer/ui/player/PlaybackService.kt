package io.github.pierrebog.lasermediaplayer.ui.player

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import io.github.pierrebog.lasermediaplayer.LASER_TAG
import io.github.pierrebog.lasermediaplayer.R

/**
 * Keeps the audio screen's playback going out of sight - Home, the screen
 * off: without a foreground service, Android may freeze LMP, and from
 * Android 17 on silences it. Media3 makes it one while the session plays,
 * and ten minutes into a pause, with a notification to control playback.
 *
 * It holds no player: [PlayerController] plays, and the audio screen's
 * [PlaybackSession] is lent to it, from its creation to its release. Not
 * declared to other apps (no intent filter): they have the session itself,
 * and a media key pressed with no playback has nothing to start.
 */
@OptIn(markerClass = [UnstableApi::class])
class PlaybackService : MediaSessionService() {

    override fun onCreate() {
        super.onCreate()
        running = this
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build()
            .apply { setSmallIcon(R.drawable.ic_disc) })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        /* First: the notification's own commands are for this session. */
        lent?.let(::addSession)
        super.onStartCommand(intent, flags, startId)
        /* Killed with the process, playback is over: nothing to restart. */
        return START_NOT_STICKY
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = lent

    override fun onDestroy() {
        if (running === this) running = null
        super.onDestroy()
    }

    companion object {
        private var running: PlaybackService? = null
        /* The session of the playback going on. */
        private var lent: MediaSession? = null

        /** [session]'s playback starts, LMP being shown: only then may the
         * service start, and later play out of sight. */
        fun lend(context: Context, session: MediaSession) {
            lent = session
            try {
                context.startService(Intent(context, PlaybackService::class.java))
            } catch (e: IllegalStateException) {
                /* Left already: it plays on as long as Android lets it. */
                Log.w(LASER_TAG, "no playback service", e)
            }
        }

        /** [session]'s playback is over: before the session is released. */
        fun takeBack(context: Context, session: MediaSession) {
            running?.let { if (it.isSessionAdded(session)) it.removeSession(session) }
            /* Another playback started meanwhile: the service is its own. */
            if (lent !== session) return
            lent = null
            context.stopService(Intent(context, PlaybackService::class.java))
        }
    }
}
