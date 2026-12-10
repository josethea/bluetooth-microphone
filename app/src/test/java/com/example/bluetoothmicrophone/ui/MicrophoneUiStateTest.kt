package com.example.bluetoothmicrophone.ui

import com.example.bluetoothmicrophone.audio.EngineStats
import com.example.bluetoothmicrophone.routing.AudioDeviceRef
import com.example.bluetoothmicrophone.routing.DeviceKind
import com.example.bluetoothmicrophone.session.SessionError
import com.example.bluetoothmicrophone.session.SessionSnapshot
import com.example.bluetoothmicrophone.session.SessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MicrophoneUiStateTest {
    private val a = AudioDeviceRef(1, DeviceKind.BLUETOOTH_A2DP, "A")
    private val b = AudioDeviceRef(2, DeviceKind.BLUETOOTH_A2DP, "B")
    private val granted = LocalUiInputs(micPermission = PermissionStatus.GRANTED)

    @Test
    fun startDisabledWithoutBluetoothOutput() {
        val ui = buildUiState(SessionSnapshot(), EngineStats.ZERO, emptyList(), granted)
        assertFalse(ui.startEnabled)
        assertNull(ui.selectedOutput)
    }

    @Test
    fun firstOutputSelectedByDefault() {
        val ui = buildUiState(SessionSnapshot(), EngineStats.ZERO, listOf(a, b), granted)
        assertEquals(a, ui.selectedOutput)
        assertTrue(ui.startEnabled)
        assertFalse(ui.showStop)
    }

    @Test
    fun explicitSelectionWinsThenPreferredName() {
        assertEquals(b, buildUiState(SessionSnapshot(), EngineStats.ZERO, listOf(a, b), granted.copy(selectedOutputId = 2)).selectedOutput)
        assertEquals(b, buildUiState(SessionSnapshot(), EngineStats.ZERO, listOf(a, b), granted.copy(preferredOutputName = "B")).selectedOutput)
        // A vanished selection falls back to an available device.
        assertEquals(a, buildUiState(SessionSnapshot(), EngineStats.ZERO, listOf(a), granted.copy(selectedOutputId = 2)).selectedOutput)
    }

    @Test
    fun activeSessionShowsStopAndLocksSelection() {
        val snap = SessionSnapshot(state = SessionState.Streaming, selectedOutput = b)
        val ui = buildUiState(snap, EngineStats.ZERO, listOf(a, b), granted)
        assertTrue(ui.showStop)
        assertTrue(ui.stopEnabled)
        assertFalse(ui.startEnabled)
        assertFalse(ui.canChangeOutput)
        assertEquals(b, ui.selectedOutput)
    }

    @Test
    fun stoppingDisablesStopButton() {
        val ui = buildUiState(SessionSnapshot(state = SessionState.Stopping), EngineStats.ZERO, listOf(a), granted)
        assertTrue(ui.showStop)
        assertFalse(ui.stopEnabled)
    }

    @Test
    fun permanentlyDeniedPermissionDisablesStart() {
        val ui = buildUiState(
            SessionSnapshot(), EngineStats.ZERO, listOf(a),
            LocalUiInputs(micPermission = PermissionStatus.PERMANENTLY_DENIED),
        )
        assertFalse(ui.startEnabled)
    }

    @Test
    fun notYetGrantedPermissionStillAllowsStartToTriggerRequest() {
        val ui = buildUiState(SessionSnapshot(), EngineStats.ZERO, listOf(a), LocalUiInputs())
        assertTrue(ui.startEnabled)
    }

    @Test
    fun errorIsExposedAndRetryAllowed() {
        val ui = buildUiState(SessionSnapshot(state = SessionState.Error(SessionError.RouteLost)), EngineStats.ZERO, listOf(a), granted)
        assertEquals(SessionError.RouteLost, ui.error)
        assertTrue(ui.startEnabled)
    }

    @Test
    fun meterMapsRmsToDbfsWindow() {
        assertEquals(0f, meterFraction(0f), 0f)
        assertEquals(1f, meterFraction(1f), 1e-4f)
        assertEquals(0.5f, meterFraction(0.031622775f), 1e-3f) // -30 dBFS
        assertEquals(0f, meterFraction(0.0001f), 0f) // -80 dBFS is below the window
        assertEquals(0f, meterFraction(Float.NaN), 0f)
    }
}
