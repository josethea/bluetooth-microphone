package com.example.bluetoothmicrophone.ui

import com.example.bluetoothmicrophone.audio.EngineStats
import com.example.bluetoothmicrophone.audio.PcmProcessor
import com.example.bluetoothmicrophone.routing.AudioDeviceRef
import com.example.bluetoothmicrophone.session.SessionError
import com.example.bluetoothmicrophone.session.SessionSnapshot
import com.example.bluetoothmicrophone.session.SessionState
import kotlin.math.log10

enum class PermissionStatus { GRANTED, NOT_GRANTED, PERMANENTLY_DENIED }

/** UI-local inputs that are not part of the service-owned session. */
data class LocalUiInputs(
    val selectedOutputId: Int? = null,
    val preferredOutputName: String? = null,
    val gain: Float = PcmProcessor.DEFAULT_GAIN,
    val micPermission: PermissionStatus = PermissionStatus.NOT_GRANTED,
    val notificationsDenied: Boolean = false,
    val diagnosticsExpanded: Boolean = false,
)

/** Immutable screen state; built by [buildUiState]. */
data class MicrophoneUiState(
    val sessionState: SessionState = SessionState.Idle,
    val outputs: List<AudioDeviceRef> = emptyList(),
    val selectedOutput: AudioDeviceRef? = null,
    val canChangeOutput: Boolean = true,
    val snapshot: SessionSnapshot = SessionSnapshot(),
    val stats: EngineStats = EngineStats.ZERO,
    val meterFraction: Float = 0f,
    val micPermission: PermissionStatus = PermissionStatus.NOT_GRANTED,
    val notificationsDenied: Boolean = false,
    val gain: Float = PcmProcessor.DEFAULT_GAIN,
    val startEnabled: Boolean = false,
    val showStop: Boolean = false,
    val stopEnabled: Boolean = false,
    val error: SessionError? = null,
    val diagnosticsExpanded: Boolean = false,
)

fun buildUiState(
    snapshot: SessionSnapshot,
    stats: EngineStats,
    outputs: List<AudioDeviceRef>,
    local: LocalUiInputs,
): MicrophoneUiState {
    val state = snapshot.state
    val active = state.isActive
    val selected = if (active && snapshot.selectedOutput != null) {
        snapshot.selectedOutput
    } else {
        outputs.firstOrNull { it.id == local.selectedOutputId }
            ?: outputs.firstOrNull { local.preferredOutputName != null && it.name == local.preferredOutputName }
            ?: outputs.firstOrNull()
    }
    return MicrophoneUiState(
        sessionState = state,
        outputs = outputs,
        selectedOutput = selected,
        canChangeOutput = !active,
        snapshot = snapshot,
        stats = stats,
        meterFraction = meterFraction(stats.level),
        micPermission = local.micPermission,
        notificationsDenied = local.notificationsDenied,
        gain = local.gain,
        startEnabled = !active && selected != null && local.micPermission != PermissionStatus.PERMANENTLY_DENIED,
        showStop = active,
        stopEnabled = state == SessionState.Starting || state == SessionState.Streaming,
        error = (state as? SessionState.Error)?.error,
        diagnosticsExpanded = local.diagnosticsExpanded,
    )
}

/** Maps normalised RMS to a 0..1 meter over a -60..0 dBFS window (display only, not calibrated). */
fun meterFraction(rms: Float): Float {
    if (rms <= 0f || rms.isNaN()) return 0f
    val db = 20f * log10(rms)
    return ((db + METER_RANGE_DB) / METER_RANGE_DB).coerceIn(0f, 1f)
}

private const val METER_RANGE_DB = 60f
