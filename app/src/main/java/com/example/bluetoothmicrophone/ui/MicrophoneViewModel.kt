package com.example.bluetoothmicrophone.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.bluetoothmicrophone.AppContainer
import com.example.bluetoothmicrophone.audio.PcmProcessor
import com.example.bluetoothmicrophone.data.SettingsStore
import com.example.bluetoothmicrophone.routing.AudioRouteMonitor
import com.example.bluetoothmicrophone.session.SessionStateSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Narrow command surface so the ViewModel never owns capture. */
interface SessionCommands {
    fun start(outputId: Int?, gain: Float)
    fun stop()
    fun setGain(gain: Float)
}

class MicrophoneViewModel(
    session: SessionStateSource,
    routes: AudioRouteMonitor,
    private val commands: SessionCommands,
    private val settings: SettingsStore,
) : ViewModel() {

    private val local = MutableStateFlow(LocalUiInputs())
    private var visible = false

    val uiState: StateFlow<MicrophoneUiState> =
        combine(session.snapshot, session.liveStats, routes.outputs, local) { snapshot, stats, outputs, inputs ->
            buildUiState(snapshot, stats, outputs, inputs)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            buildUiState(session.snapshot.value, session.liveStats.value, routes.outputs.value, local.value),
        )

    init {
        viewModelScope.launch {
            val gain = settings.gain.first()
            val name = settings.lastOutputName.first()
            local.update { it.copy(gain = gain, preferredOutputName = name) }
        }
    }

    fun setVisible(isVisible: Boolean) {
        visible = isVisible
    }

    fun onMicPermission(status: PermissionStatus) = local.update { it.copy(micPermission = status) }

    fun onNotificationPermission(denied: Boolean) = local.update { it.copy(notificationsDenied = denied) }

    fun selectOutput(id: Int) {
        if (uiState.value.canChangeOutput) local.update { it.copy(selectedOutputId = id) }
    }

    /** Explicit user action only; requires a visible Activity and granted permission. */
    fun start() {
        val state = uiState.value
        if (!visible || !state.startEnabled || state.micPermission != PermissionStatus.GRANTED) return
        val output = state.selectedOutput ?: return
        viewModelScope.launch { settings.setLastOutputName(output.name) }
        commands.start(output.id, state.gain)
    }

    fun stop() = commands.stop()

    /** Clears an error back to Idle without starting anything. */
    fun dismissError() = commands.stop()

    fun onGainChange(gain: Float) {
        val clamped = PcmProcessor.clampGain(gain)
        local.update { it.copy(gain = clamped) }
        commands.setGain(clamped)
    }

    fun onGainChangeFinished() {
        val gain = local.value.gain
        viewModelScope.launch { settings.setGain(gain) }
    }

    fun toggleDiagnostics() = local.update { it.copy(diagnosticsExpanded = !it.diagnosticsExpanded) }

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L

        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val controller = container.sessionController
                val launcher = container.sessionLauncher
                MicrophoneViewModel(
                    session = controller,
                    routes = container.routeMonitor,
                    commands = object : SessionCommands {
                        override fun start(outputId: Int?, gain: Float) = launcher.start(outputId, gain)
                        override fun stop() = launcher.stop()
                        override fun setGain(gain: Float) = controller.setGain(gain)
                    },
                    settings = container.settings,
                )
            }
        }
    }
}
