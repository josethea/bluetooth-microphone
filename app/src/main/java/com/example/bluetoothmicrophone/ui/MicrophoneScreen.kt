package com.example.bluetoothmicrophone.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.bluetoothmicrophone.R
import com.example.bluetoothmicrophone.audio.PcmProcessor
import com.example.bluetoothmicrophone.routing.AudioDeviceRef
import com.example.bluetoothmicrophone.routing.DeviceKind
import com.example.bluetoothmicrophone.session.MusicHint
import com.example.bluetoothmicrophone.session.SessionState
import com.example.bluetoothmicrophone.ui.components.LabeledValue
import com.example.bluetoothmicrophone.ui.components.LevelMeter
import com.example.bluetoothmicrophone.ui.components.OutputSelector
import com.example.bluetoothmicrophone.ui.components.SectionCard
import com.example.bluetoothmicrophone.ui.components.deviceDisplayName
import com.example.bluetoothmicrophone.ui.components.deviceKindLabel
import com.example.bluetoothmicrophone.ui.components.focusStatusLabel
import com.example.bluetoothmicrophone.ui.components.sessionErrorMessage
import com.example.bluetoothmicrophone.ui.components.sessionStateLabel
import com.example.bluetoothmicrophone.ui.theme.BluetoothMicrophoneTheme
import java.text.DateFormat
import java.util.Date

data class MicrophoneActions(
    val onStart: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onDismissError: () -> Unit = {},
    val onSelectOutput: (Int) -> Unit = {},
    val onGainChange: (Float) -> Unit = {},
    val onGainChangeFinished: () -> Unit = {},
    val onOpenBluetoothSettings: () -> Unit = {},
    val onOpenAppSettings: () -> Unit = {},
    val onRequestNotifications: () -> Unit = {},
    val onToggleDiagnostics: () -> Unit = {},
)

object TestTags {
    const val START_STOP = "start_stop_button"
    const val ERROR_CARD = "error_card"
    const val NO_OUTPUT = "no_output_message"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MicrophoneScreen(state: MicrophoneUiState, actions: MicrophoneActions) {
    Scaffold(
        topBar = { CenterAlignedTopAppBar(title = { Text(stringResource(R.string.app_name)) }) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.error?.let { ErrorCard(state, actions) }
            OutputCard(state, actions)
            PermissionCard(state, actions)
            StartStopButton(state, actions)
            LevelAndGainCard(state, actions)
            SessionCard(state)
            WarningCard()
            DiagnosticsCard(state, actions)
        }
    }
}

@Composable
private fun ErrorCard(state: MicrophoneUiState, actions: MicrophoneActions) {
    val error = state.error ?: return
    SectionCard(
        title = stringResource(R.string.error_title),
        modifier = Modifier.testTag(TestTags.ERROR_CARD),
        containerColor = MaterialTheme.colorScheme.errorContainer,
    ) {
        Text(
            sessionErrorMessage(error),
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Text(stringResource(R.string.error_no_auto_restart), style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = actions.onDismissError) { Text(stringResource(R.string.action_dismiss)) }
        }
    }
}

@Composable
private fun OutputCard(state: MicrophoneUiState, actions: MicrophoneActions) {
    SectionCard(title = stringResource(R.string.section_output)) {
        if (state.outputs.isEmpty()) {
            Text(
                stringResource(R.string.no_bluetooth_output),
                modifier = Modifier.testTag(TestTags.NO_OUTPUT),
            )
        } else {
            Text(stringResource(R.string.connected_candidates), style = MaterialTheme.typography.labelLarge)
            OutputSelector(
                outputs = state.outputs,
                selectedId = state.selectedOutput?.id,
                enabled = state.canChangeOutput,
                onSelect = actions.onSelectOutput,
            )
        }
        val actual = state.snapshot.actualOutput
        LabeledValue(
            stringResource(R.string.actual_output),
            actual?.let { "${deviceDisplayName(it)} · ${deviceKindLabel(it.kind)}" }
                ?: stringResource(R.string.not_streaming),
        )
        val input = state.snapshot.actualInput
        LabeledValue(
            stringResource(R.string.actual_input),
            input?.let { deviceKindLabel(it.kind) } ?: stringResource(R.string.not_streaming),
        )
        if (state.sessionState.isActive) {
            LabeledValue(
                stringResource(R.string.route_check),
                stringResource(if (state.snapshot.routesVerified) R.string.route_verified else R.string.route_pending),
            )
        }
        OutlinedButton(onClick = actions.onOpenBluetoothSettings) {
            Text(stringResource(R.string.action_bluetooth_settings))
        }
    }
}

@Composable
private fun PermissionCard(state: MicrophoneUiState, actions: MicrophoneActions) {
    SectionCard(title = stringResource(R.string.section_permissions)) {
        LabeledValue(
            stringResource(R.string.mic_permission),
            stringResource(
                when (state.micPermission) {
                    PermissionStatus.GRANTED -> R.string.permission_granted
                    PermissionStatus.NOT_GRANTED -> R.string.permission_not_granted
                    PermissionStatus.PERMANENTLY_DENIED -> R.string.permission_permanently_denied
                },
            ),
        )
        if (state.micPermission != PermissionStatus.GRANTED) {
            Text(stringResource(R.string.mic_rationale), style = MaterialTheme.typography.bodySmall)
        }
        if (state.micPermission == PermissionStatus.PERMANENTLY_DENIED) {
            OutlinedButton(onClick = actions.onOpenAppSettings) { Text(stringResource(R.string.action_app_settings)) }
        }
        if (state.notificationsDenied) {
            Text(stringResource(R.string.notifications_denied), style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = actions.onOpenAppSettings) { Text(stringResource(R.string.action_app_settings)) }
        }
    }
}

@Composable
private fun StartStopButton(state: MicrophoneUiState, actions: MicrophoneActions) {
    val stateLabel = sessionStateLabel(state.sessionState)
    if (state.showStop) {
        Button(
            onClick = actions.onStop,
            enabled = state.stopEnabled,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp)
                .testTag(TestTags.START_STOP)
                .semantics { stateDescription = stateLabel },
        ) {
            Text(stringResource(R.string.action_stop_mic), style = MaterialTheme.typography.titleLarge)
        }
    } else {
        Button(
            onClick = actions.onStart,
            enabled = state.startEnabled,
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp)
                .testTag(TestTags.START_STOP)
                .semantics { stateDescription = stateLabel },
        ) {
            Text(stringResource(R.string.action_start_mic), style = MaterialTheme.typography.titleLarge)
        }
    }
    Text(
        stringResource(R.string.session_state, stateLabel),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun LevelAndGainCard(state: MicrophoneUiState, actions: MicrophoneActions) {
    SectionCard(title = stringResource(R.string.section_level)) {
        LevelMeter(state.meterFraction)
        Text(stringResource(R.string.meter_note), style = MaterialTheme.typography.bodySmall)
        val locale = LocalLocale.current.platformLocale
        val gainText = String.format(locale, "%.2f×", state.gain)
        val gainDescription = stringResource(R.string.gain_content_description, gainText)
        Text(stringResource(R.string.gain_label, gainText))
        val sliderState = remember {
            SliderState(state.gain, 0, PcmProcessor.MIN_GAIN..PcmProcessor.MAX_GAIN)
        }
        LaunchedEffect(state.gain) { sliderState.value = state.gain }
        Slider(
            state = sliderState,
            onValueChange = {
                sliderState.value = it
                actions.onGainChange(it)
            },
            onValueChangeFinished = actions.onGainChangeFinished,
            modifier = Modifier.semantics { contentDescription = gainDescription },
        )
        Text(stringResource(R.string.gain_note), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SessionCard(state: MicrophoneUiState) {
    SectionCard(title = stringResource(R.string.section_session)) {
        LabeledValue(stringResource(R.string.music_hint), musicHintText(state.snapshot.musicHint))
        LabeledValue(stringResource(R.string.focus_status), focusStatusLabel(state.snapshot.focus))
        Text(stringResource(R.string.ducking_note), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun musicHintText(hint: MusicHint?): String {
    if (hint == null) return stringResource(R.string.music_hint_none)
    val locale = LocalLocale.current.platformLocale
    val time = DateFormat.getTimeInstance(DateFormat.MEDIUM, locale).format(Date(hint.sampledAtMillis))
    return when (hint.musicActive) {
        true -> stringResource(R.string.music_hint_active, time)
        false -> stringResource(R.string.music_hint_inactive, time)
        null -> stringResource(R.string.music_hint_unavailable, time)
    }
}

@Composable
private fun WarningCard() {
    SectionCard(title = stringResource(R.string.section_warning)) {
        Text(stringResource(R.string.latency_warning), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun DiagnosticsCard(state: MicrophoneUiState, actions: MicrophoneActions) {
    SectionCard(title = stringResource(R.string.section_diagnostics)) {
        TextButton(onClick = actions.onToggleDiagnostics) {
            Text(stringResource(if (state.diagnosticsExpanded) R.string.action_hide_diagnostics else R.string.action_show_diagnostics))
        }
        if (!state.diagnosticsExpanded) return@SectionCard
        val format = state.snapshot.format
        val na = stringResource(R.string.not_available)
        LabeledValue(stringResource(R.string.diag_format), format?.let { "${it.encoding} · ${it.sampleRate} Hz · ${it.channelCount} ch" } ?: na)
        LabeledValue(
            stringResource(R.string.diag_buffers),
            format?.let {
                stringResource(
                    R.string.diag_buffers_value,
                    it.recordBufferBytes, it.recordMinBufferBytes, it.trackBufferBytes, it.trackMinBufferBytes, it.chunkFrames,
                )
            } ?: na,
        )
        LabeledValue(
            stringResource(R.string.diag_preferred),
            format?.let { "in=${it.preferredInputAccepted} out=${it.preferredOutputAccepted}" } ?: na,
        )
        LabeledValue(stringResource(R.string.diag_selected_type), state.selectedOutput?.let { deviceKindLabel(it.kind) } ?: na)
        LabeledValue(stringResource(R.string.diag_actual_type), state.snapshot.actualOutput?.let { deviceKindLabel(it.kind) } ?: na)
        val stats = state.stats
        LabeledValue(stringResource(R.string.diag_underruns), stats.underruns?.toString() ?: na)
        LabeledValue(stringResource(R.string.diag_errors), "read=${stats.readErrors} write=${stats.writeErrors} stalls=${stats.stalledWrites}")
        LabeledValue(stringResource(R.string.diag_clipped), stats.clippedSamples.toString())
        LabeledValue(stringResource(R.string.diag_frames), stats.framesStreamed.toString())
        Text(stringResource(R.string.diag_focus_transitions), style = MaterialTheme.typography.labelLarge)
        val timeFormat = DateFormat.getTimeInstance(DateFormat.MEDIUM, LocalLocale.current.platformLocale)
        if (state.snapshot.focusTransitions.isEmpty()) Text(na)
        state.snapshot.focusTransitions.forEach {
            Text("${timeFormat.format(Date(it.atMillis))}  ${it.label}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun MicrophoneScreenPreview() {
    BluetoothMicrophoneTheme(dynamicColor = false) {
        MicrophoneScreen(
            state = MicrophoneUiState(
                sessionState = SessionState.Idle,
                outputs = listOf(AudioDeviceRef(1, DeviceKind.BLUETOOTH_A2DP, "Speaker")),
                selectedOutput = AudioDeviceRef(1, DeviceKind.BLUETOOTH_A2DP, "Speaker"),
                micPermission = PermissionStatus.GRANTED,
                startEnabled = true,
            ),
            actions = MicrophoneActions(),
        )
    }
}
