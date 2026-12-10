package com.example.bluetoothmicrophone.routing

import kotlinx.coroutines.flow.StateFlow

/** Platform-independent device categories used by the session logic. */
enum class DeviceKind(val isBluetoothMediaOutput: Boolean) {
    BLUETOOTH_A2DP(true),
    BLE_SPEAKER(true),
    BLE_HEADSET(true),
    BLUETOOTH_SCO(false),
    BUILTIN_MIC(false),
    BUILTIN_SPEAKER(false),
    BUILTIN_EARPIECE(false),
    WIRED(false),
    USB(false),
    OTHER(false),
}

/** A device reference without addresses or other sensitive identifiers. */
data class AudioDeviceRef(val id: Int, val kind: DeviceKind, val name: String)

data class RoutedDevices(val input: AudioDeviceRef?, val output: AudioDeviceRef?) {
    companion object {
        val NONE = RoutedDevices(null, null)
    }
}

interface AudioRouteMonitor {
    /** Connected, supported Bluetooth media output candidates; updated by device callbacks. */
    val outputs: StateFlow<List<AudioDeviceRef>>

    /** The handset's built-in microphone, if the platform lists one. */
    fun builtInMic(): AudioDeviceRef?
}

sealed interface RouteCheck {
    data object Ok : RouteCheck
    /** No routed device reported yet. */
    data object Pending : RouteCheck
    data class Mismatch(val reason: MismatchReason) : RouteCheck
}

enum class MismatchReason {
    OUTPUT_NOT_BLUETOOTH,
    OUTPUT_DIFFERENT_DEVICE,
    INPUT_NOT_BUILT_IN,
}

/** Pure decision logic: the session fails closed unless both actual routes are confirmed. */
object RouteVerifier {
    fun checkOutput(selected: AudioDeviceRef, routed: AudioDeviceRef?): RouteCheck = when {
        routed == null -> RouteCheck.Pending
        !routed.kind.isBluetoothMediaOutput -> RouteCheck.Mismatch(MismatchReason.OUTPUT_NOT_BLUETOOTH)
        routed.id != selected.id -> RouteCheck.Mismatch(MismatchReason.OUTPUT_DIFFERENT_DEVICE)
        else -> RouteCheck.Ok
    }

    fun checkInput(routed: AudioDeviceRef?): RouteCheck = when {
        routed == null -> RouteCheck.Pending
        routed.kind != DeviceKind.BUILTIN_MIC -> RouteCheck.Mismatch(MismatchReason.INPUT_NOT_BUILT_IN)
        else -> RouteCheck.Ok
    }
}
