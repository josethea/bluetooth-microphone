package com.example.bluetoothmicrophone.session

import com.example.bluetoothmicrophone.audio.StreamFormat
import com.example.bluetoothmicrophone.routing.AudioDeviceRef

sealed interface SessionState {
    data object Idle : SessionState
    data object Starting : SessionState
    data object Streaming : SessionState
    data object Stopping : SessionState
    data class Error(val error: SessionError) : SessionState

    /** True while resources may be held or a session is being set up. */
    val isActive: Boolean get() = this == Starting || this == Streaming || this == Stopping
}

enum class FocusStatus { NOT_REQUESTED, REQUESTED, GRANTED, DENIED, LOST, RELEASED }

/** Best-effort AudioManager.isMusicActive sample taken before our own playback starts. */
data class MusicHint(
    /** Null when the platform call failed. */
    val musicActive: Boolean?,
    val sampledAtMillis: Long,
)

data class FocusTransition(val atMillis: Long, val label: String)

/** Immutable, service-owned session snapshot observed by the UI. */
data class SessionSnapshot(
    val state: SessionState = SessionState.Idle,
    val sessionId: Long = 0,
    val selectedOutput: AudioDeviceRef? = null,
    val actualOutput: AudioDeviceRef? = null,
    val actualInput: AudioDeviceRef? = null,
    val routesVerified: Boolean = false,
    val focus: FocusStatus = FocusStatus.NOT_REQUESTED,
    val musicHint: MusicHint? = null,
    val format: StreamFormat? = null,
    val focusTransitions: List<FocusTransition> = emptyList(),
)
