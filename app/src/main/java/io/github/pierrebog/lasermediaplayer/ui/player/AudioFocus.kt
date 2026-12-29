package io.github.pierrebog.lasermediaplayer.ui.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import io.github.pierrebog.lasermediaplayer.LASER_TAG
import io.github.pierrebog.lasermediaplayer.drive.registerReceiverCompat

/**
 * Android's audio focus for one playback: the app that has it plays, the
 * others stop. Taken as playback starts, and again after another app took
 * it; kept through a pause, and let go with the playback ([abandon]).
 *
 * All of it on the main thread, [listener]'s calls included.
 *
 * @param music the audio screen, rather than a film
 */
class AudioFocus(context: Context, private val music: Boolean, private val listener: Listener) {

    interface Listener {
        /** Another app plays from now on. */
        fun onFocusLost()
        /** A call, or another short sound: [onFocusBack] follows it. */
        fun onFocusPaused()
        fun onFocusBack()
        /** A notification's sound: playback goes on, quieter while [on].
         * From Android 8 on, the system does it by itself. */
        fun onFocusDucked(on: Boolean)
    }

    private val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var held = false
    private var ducked = false

    private val onChange = AudioManager.OnAudioFocusChangeListener { change ->
        Log.d(LASER_TAG, "audio focus: $change")
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                held = true
                if (ducked) {
                    ducked = false
                    listener.onFocusDucked(false)
                }
                listener.onFocusBack()
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                held = false
                listener.onFocusLost()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                held = false
                listener.onFocusPaused()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                ducked = true
                listener.onFocusDucked(true)
            }
        }
    }

    /* An AudioFocusRequest, from Android 8 on. */
    private var request: Any? = null

    /** Takes the focus, if this playback does not have it. False if the
     * system refuses it, as during a call. */
    fun take(): Boolean {
        if (held) return true
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val asked = request as AudioFocusRequest?
                ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(if (music) AudioAttributes.CONTENT_TYPE_MUSIC
                                        else AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build())
                    .setOnAudioFocusChangeListener(onChange, Handler(Looper.getMainLooper()))
                    .build().also { request = it }
            manager.requestAudioFocus(asked)
        } else {
            @Suppress("DEPRECATION")
            manager.requestAudioFocus(onChange, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }
        held = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return held
    }

    fun abandon() {
        held = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            (request as AudioFocusRequest?)?.let { manager.abandonAudioFocusRequest(it) }
        else
            @Suppress("DEPRECATION")
            manager.abandonAudioFocus(onChange)
    }
}

/**
 * Tells [onUnplugged] when headphones, or a Bluetooth speaker, go: the sound
 * would go on through the device's own speaker.
 *
 * Android announces it (ACTION_AUDIO_BECOMING_NOISY) for an HDMI output too,
 * which goes for a moment when the display changes its refresh rate for a
 * film (DisplayRate): only told when headphones were there.
 */
class HeadphoneWatch(private val context: Context, private val onUnplugged: () -> Unit) {

    private val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val present = HashSet<Int>()
    /* When the last headphones went, as SystemClock.elapsedRealtime(): the
     * announcement may come after them. */
    private var goneAt = 0L

    private val devices = object : AudioDeviceCallback() {
        /* Called at once with the devices there. */
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            added.forEach { if (it.isSink && it.type in HEADPHONES) present += it.id }
        }

        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            removed.forEach { if (present.remove(it.id)) goneAt = SystemClock.elapsedRealtime() }
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != AudioManager.ACTION_AUDIO_BECOMING_NOISY) return
            val headphones = present.isNotEmpty() ||
                goneAt != 0L && SystemClock.elapsedRealtime() - goneAt < JUST_GONE_MS
            Log.d(LASER_TAG, "audio output going, headphones $headphones")
            if (headphones) onUnplugged()
        }
    }

    fun start() {
        manager.registerAudioDeviceCallback(devices, Handler(Looper.getMainLooper()))
        registerReceiverCompat(context, receiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
    }

    fun stop() {
        manager.unregisterAudioDeviceCallback(devices)
        context.unregisterReceiver(receiver)
    }

    private companion object {
        const val JUST_GONE_MS = 3_000L
        /* The constants are inlined: those Android 6 does not know are
         * types it never gives. */
        val HEADPHONES = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_ACCESSORY, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            /* From Android 8, 9, 12 and 13 on. */
            22 /* TYPE_USB_HEADSET */, 23 /* TYPE_HEARING_AID */,
            26 /* TYPE_BLE_HEADSET */, 27 /* TYPE_BLE_SPEAKER */,
            30 /* TYPE_BLE_BROADCAST */,
        )
    }
}
