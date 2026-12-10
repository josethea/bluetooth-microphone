package com.example.bluetoothmicrophone.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.example.bluetoothmicrophone.R
import com.example.bluetoothmicrophone.audio.FocusChange
import com.example.bluetoothmicrophone.routing.MismatchReason
import com.example.bluetoothmicrophone.session.FocusStatus
import com.example.bluetoothmicrophone.session.SessionError
import com.example.bluetoothmicrophone.session.SessionState

@Composable
fun sessionStateLabel(state: SessionState): String = stringResource(
    when (state) {
        SessionState.Idle -> R.string.state_idle
        SessionState.Starting -> R.string.state_starting
        SessionState.Streaming -> R.string.state_streaming
        SessionState.Stopping -> R.string.state_stopping
        is SessionState.Error -> R.string.state_error
    },
)

@Composable
fun focusStatusLabel(status: FocusStatus): String = stringResource(
    when (status) {
        FocusStatus.NOT_REQUESTED -> R.string.focus_not_requested
        FocusStatus.REQUESTED -> R.string.focus_requested
        FocusStatus.GRANTED -> R.string.focus_granted
        FocusStatus.DENIED -> R.string.focus_denied
        FocusStatus.LOST -> R.string.focus_lost
        FocusStatus.RELEASED -> R.string.focus_released
    },
)

@Composable
private fun mismatchLabel(reason: MismatchReason?): String = stringResource(
    when (reason) {
        MismatchReason.OUTPUT_NOT_BLUETOOTH -> R.string.mismatch_output_not_bt
        MismatchReason.OUTPUT_DIFFERENT_DEVICE -> R.string.mismatch_output_other
        MismatchReason.INPUT_NOT_BUILT_IN -> R.string.mismatch_input
        null -> R.string.mismatch_unknown
    },
)

@Composable
fun sessionErrorMessage(error: SessionError): String = when (error) {
    SessionError.NoOutput -> stringResource(R.string.error_no_output)
    SessionError.PermissionMissing -> stringResource(R.string.error_permission)
    SessionError.FocusDenied -> stringResource(R.string.error_focus_denied)
    is SessionError.FocusLost -> stringResource(
        if (error.change == FocusChange.LOSS_TRANSIENT_CAN_DUCK) R.string.error_focus_lost_duck else R.string.error_focus_lost,
    )
    SessionError.RouteLost -> stringResource(R.string.error_route_lost)
    is SessionError.RouteUnexpected -> stringResource(R.string.error_route_unexpected, mismatchLabel(error.reason))
    is SessionError.RouteUnverified -> stringResource(R.string.error_route_unverified, mismatchLabel(error.reason))
    is SessionError.CaptureInitFailed -> stringResource(R.string.error_capture, error.detail)
    is SessionError.PlaybackInitFailed -> stringResource(R.string.error_playback, error.detail)
    is SessionError.WorkerError -> stringResource(R.string.error_worker, error.detail)
    SessionError.ServiceDestroyed -> stringResource(R.string.error_service_destroyed)
    is SessionError.ServiceStartBlocked -> stringResource(R.string.error_service_blocked, error.detail)
}
