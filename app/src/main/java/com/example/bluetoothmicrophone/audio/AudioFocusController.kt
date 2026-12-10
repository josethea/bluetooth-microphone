package com.example.bluetoothmicrophone.audio

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

enum class FocusChange { GAIN, LOSS, LOSS_TRANSIENT, LOSS_TRANSIENT_CAN_DUCK, UNKNOWN }

enum class FocusResult { GRANTED, DENIED }

/** Requests and releases the session's transient, duckable audio focus. */
interface AudioFocusController {
    /**
     * Requests AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK. Delayed gain is disabled, so the result is
     * either granted or denied. [onChange] may be called on any thread.
     */
    fun request(onChange: (FocusChange) -> Unit): FocusResult

    /** Abandons exactly the request that was granted. Idempotent. */
    fun abandon()
}

object SessionAudioAttributes {
    /** Shared by the AudioTrack and the focus request so the system sees one consistent use case. */
    val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
}

class AndroidAudioFocusController(private val audioManager: AudioManager) : AudioFocusController {
    private val lock = Any()
    private var held: AudioFocusRequest? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun request(onChange: (FocusChange) -> Unit): FocusResult {
        abandon()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(SessionAudioAttributes.ATTRIBUTES)
            .setAcceptsDelayedFocusGain(false)
            // We stop on CAN_DUCK, so ask the system to deliver that callback instead of
            // ducking our own stream automatically.
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change -> onChange(map(change)) }, handler)
            .build()
        return when (audioManager.requestAudioFocus(request)) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> {
                synchronized(lock) { held = request }
                FocusResult.GRANTED
            }
            AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> {
                // Not expected because delayed gain is disabled; treat it as a denial and clean up.
                audioManager.abandonAudioFocusRequest(request)
                FocusResult.DENIED
            }
            else -> FocusResult.DENIED
        }
    }

    override fun abandon() {
        val request = synchronized(lock) { held.also { held = null } } ?: return
        audioManager.abandonAudioFocusRequest(request)
    }

    private fun map(change: Int): FocusChange = when (change) {
        AudioManager.AUDIOFOCUS_GAIN -> FocusChange.GAIN
        AudioManager.AUDIOFOCUS_LOSS -> FocusChange.LOSS
        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> FocusChange.LOSS_TRANSIENT
        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> FocusChange.LOSS_TRANSIENT_CAN_DUCK
        else -> FocusChange.UNKNOWN
    }
}
