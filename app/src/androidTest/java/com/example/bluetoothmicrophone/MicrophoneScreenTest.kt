package com.example.bluetoothmicrophone

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.bluetoothmicrophone.routing.AudioDeviceRef
import com.example.bluetoothmicrophone.routing.DeviceKind
import com.example.bluetoothmicrophone.session.SessionError
import com.example.bluetoothmicrophone.session.SessionSnapshot
import com.example.bluetoothmicrophone.session.SessionState
import com.example.bluetoothmicrophone.ui.LocalUiInputs
import com.example.bluetoothmicrophone.ui.MicrophoneActions
import com.example.bluetoothmicrophone.ui.MicrophoneScreen
import com.example.bluetoothmicrophone.ui.PermissionStatus
import com.example.bluetoothmicrophone.ui.TestTags
import com.example.bluetoothmicrophone.ui.buildUiState
import com.example.bluetoothmicrophone.ui.theme.BluetoothMicrophoneTheme
import com.example.bluetoothmicrophone.audio.EngineStats
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MicrophoneScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val speaker = AudioDeviceRef(1, DeviceKind.BLUETOOTH_A2DP, "Speaker")
    private val granted = LocalUiInputs(micPermission = PermissionStatus.GRANTED)

    @Test
    fun startDisabledWithoutBluetoothOutput() {
        val state = buildUiState(SessionSnapshot(), EngineStats.ZERO, emptyList(), granted)
        compose.setContent { BluetoothMicrophoneTheme { MicrophoneScreen(state, MicrophoneActions()) } }
        compose.onNodeWithTag(TestTags.START_STOP).assertIsNotEnabled()
        compose.onNodeWithTag(TestTags.NO_OUTPUT).assertIsDisplayed()
    }

    @Test
    fun startClickInvokesAction() {
        var starts = 0
        val state = buildUiState(SessionSnapshot(), EngineStats.ZERO, listOf(speaker), granted)
        compose.setContent {
            BluetoothMicrophoneTheme { MicrophoneScreen(state, MicrophoneActions(onStart = { starts++ })) }
        }
        compose.onNodeWithTag(TestTags.START_STOP).assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, starts) }
    }

    @Test
    fun streamingShowsEnabledStop() {
        var stops = 0
        val snapshot = SessionSnapshot(state = SessionState.Streaming, selectedOutput = speaker)
        val state = buildUiState(snapshot, EngineStats.ZERO, listOf(speaker), granted)
        compose.setContent {
            BluetoothMicrophoneTheme { MicrophoneScreen(state, MicrophoneActions(onStop = { stops++ })) }
        }
        compose.onNodeWithTag(TestTags.START_STOP).assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, stops) }
    }

    @Test
    fun errorCardIsShown() {
        val snapshot = SessionSnapshot(state = SessionState.Error(SessionError.RouteLost))
        val state = buildUiState(snapshot, EngineStats.ZERO, listOf(speaker), granted)
        compose.setContent { BluetoothMicrophoneTheme { MicrophoneScreen(state, MicrophoneActions()) } }
        compose.onNodeWithTag(TestTags.ERROR_CARD).assertIsDisplayed()
    }
}
