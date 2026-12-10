package com.example.bluetoothmicrophone.session

import com.example.bluetoothmicrophone.audio.FocusChange
import com.example.bluetoothmicrophone.routing.MismatchReason

/** Reasons a session could not start or was terminated. Details never contain device identifiers. */
sealed interface SessionError {
    data object NoOutput : SessionError
    data object PermissionMissing : SessionError
    data object FocusDenied : SessionError
    data class FocusLost(val change: FocusChange) : SessionError
    /** The selected Bluetooth output disconnected. */
    data object RouteLost : SessionError
    /** An actual route changed to something unexpected while streaming. */
    data class RouteUnexpected(val reason: MismatchReason?) : SessionError
    /** Routes could not be confirmed within the startup grace period. */
    data class RouteUnverified(val reason: MismatchReason?) : SessionError
    data class CaptureInitFailed(val detail: String) : SessionError
    data class PlaybackInitFailed(val detail: String) : SessionError
    data class WorkerError(val detail: String) : SessionError
    data object ServiceDestroyed : SessionError
    data class ServiceStartBlocked(val detail: String) : SessionError
}
