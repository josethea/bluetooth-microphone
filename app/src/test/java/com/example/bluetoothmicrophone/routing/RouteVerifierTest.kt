package com.example.bluetoothmicrophone.routing

import org.junit.Assert.assertEquals
import org.junit.Test

class RouteVerifierTest {
    private val selected = AudioDeviceRef(10, DeviceKind.BLUETOOTH_A2DP, "Speaker")

    @Test
    fun outputMatchingSelectedBluetoothDeviceIsOk() {
        assertEquals(RouteCheck.Ok, RouteVerifier.checkOutput(selected, selected.copy()))
    }

    @Test
    fun unknownOutputIsPending() {
        assertEquals(RouteCheck.Pending, RouteVerifier.checkOutput(selected, null))
    }

    @Test
    fun phoneSpeakerIsRejected() {
        assertEquals(
            RouteCheck.Mismatch(MismatchReason.OUTPUT_NOT_BLUETOOTH),
            RouteVerifier.checkOutput(selected, AudioDeviceRef(2, DeviceKind.BUILTIN_SPEAKER, "")),
        )
    }

    @Test
    fun scoIsNotAcceptedAsMediaOutput() {
        assertEquals(
            RouteCheck.Mismatch(MismatchReason.OUTPUT_NOT_BLUETOOTH),
            RouteVerifier.checkOutput(selected, AudioDeviceRef(10, DeviceKind.BLUETOOTH_SCO, "Speaker")),
        )
    }

    @Test
    fun otherBluetoothDeviceIsRejected() {
        assertEquals(
            RouteCheck.Mismatch(MismatchReason.OUTPUT_DIFFERENT_DEVICE),
            RouteVerifier.checkOutput(selected, AudioDeviceRef(11, DeviceKind.BLUETOOTH_A2DP, "Other")),
        )
    }

    @Test
    fun bleSpeakerSelectionIsAcceptedWhenRouted() {
        val ble = AudioDeviceRef(20, DeviceKind.BLE_SPEAKER, "LE")
        assertEquals(RouteCheck.Ok, RouteVerifier.checkOutput(ble, ble))
    }

    @Test
    fun inputMustBeBuiltInMic() {
        assertEquals(RouteCheck.Ok, RouteVerifier.checkInput(AudioDeviceRef(1, DeviceKind.BUILTIN_MIC, "")))
        assertEquals(RouteCheck.Pending, RouteVerifier.checkInput(null))
        assertEquals(
            RouteCheck.Mismatch(MismatchReason.INPUT_NOT_BUILT_IN),
            RouteVerifier.checkInput(AudioDeviceRef(3, DeviceKind.BLUETOOTH_SCO, "")),
        )
    }
}
