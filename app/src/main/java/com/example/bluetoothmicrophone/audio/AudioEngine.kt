package com.example.bluetoothmicrophone.audio

import com.example.bluetoothmicrophone.routing.AudioDeviceRef
import com.example.bluetoothmicrophone.routing.RoutedDevices
import com.example.bluetoothmicrophone.session.SessionError

data class EngineConfig(
    val output: AudioDeviceRef,
    /** Preferred built-in microphone, if one was found. */
    val input: AudioDeviceRef?,
    val gain: Float,
)

sealed interface EngineStartResult {
    data class Started(val format: StreamFormat) : EngineStartResult
    data class Failed(val error: SessionError) : EngineStartResult
}

/** Callbacks may arrive on any thread. */
interface EngineListener {
    fun onRoutesChanged(routes: RoutedDevices)
    fun onStats(stats: EngineStats)
    fun onError(error: SessionError)
}

/**
 * Owns the native capture/playback streams. Implementations start with voice output muted
 * (silence is written) until [setVoiceEnabled] is called after route verification.
 */
interface AudioEngine {
    /** Blocking. Opens and starts both streams; must not be called while already started. */
    fun start(config: EngineConfig, listener: EngineListener): EngineStartResult

    /** Current actual routes of the running streams (nulls if unknown or not running). */
    fun currentRoutes(): RoutedDevices

    /**
     * Enables or disables audible voice output. Enabling is refused (returns false) unless the
     * engine's own check of the current output route succeeds.
     */
    fun setVoiceEnabled(enabled: Boolean): Boolean

    /** Thread-safe; takes effect on the next processed chunk. */
    fun setGain(gain: Float)

    /** Blocking with a bounded wait. Idempotent, and safe after a partial or failed start. */
    fun stop()
}
