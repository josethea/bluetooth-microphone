package com.example.bluetoothmicrophone.ui

import com.example.bluetoothmicrophone.audio.EngineStats
import com.example.bluetoothmicrophone.data.SettingsStore
import com.example.bluetoothmicrophone.session.FakeRouteMonitor
import com.example.bluetoothmicrophone.session.SPEAKER
import com.example.bluetoothmicrophone.session.SessionSnapshot
import com.example.bluetoothmicrophone.session.SessionState
import com.example.bluetoothmicrophone.session.SessionStateSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MicrophoneViewModelTest {

    private class FakeSession : SessionStateSource {
        override val snapshot = MutableStateFlow(SessionSnapshot())
        override val liveStats: StateFlow<EngineStats> = MutableStateFlow(EngineStats.ZERO)
    }

    private class FakeCommands : SessionCommands {
        val starts = mutableListOf<Pair<Int?, Float>>()
        var stops = 0
        var lastGain = -1f
        override fun start(outputId: Int?, gain: Float) {
            starts += outputId to gain
        }
        override fun stop() {
            stops++
        }
        override fun setGain(gain: Float) {
            lastGain = gain
        }
    }

    private class FakeSettings : SettingsStore {
        override val gain: Flow<Float> = MutableStateFlow(1.25f)
        override val lastOutputName: Flow<String?> = MutableStateFlow(null)
        var savedGain: Float? = null
        var savedName: String? = null
        override suspend fun setGain(gain: Float) {
            savedGain = gain
        }
        override suspend fun setLastOutputName(name: String) {
            savedName = name
        }
    }

    private val session = FakeSession()
    private val commands = FakeCommands()
    private val settings = FakeSettings()
    private val routes = FakeRouteMonitor()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun vm() = MicrophoneViewModel(session, routes, commands, settings)

    @Test
    fun startRequiresVisibilityAndPermission() = runTest {
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        vm.start()
        assertTrue("not visible, no permission", commands.starts.isEmpty())
        vm.setVisible(true)
        vm.start()
        assertTrue("no permission", commands.starts.isEmpty())
        vm.onMicPermission(PermissionStatus.GRANTED)
        vm.start()
        assertEquals(listOf<Pair<Int?, Float>>(SPEAKER.id to 1.25f), commands.starts)
        assertEquals("Speaker A", settings.savedName)
    }

    @Test
    fun startIgnoredWhileSessionActive() = runTest {
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        vm.setVisible(true)
        vm.onMicPermission(PermissionStatus.GRANTED)
        session.snapshot.value = SessionSnapshot(state = SessionState.Streaming, selectedOutput = SPEAKER)
        vm.start()
        assertTrue(commands.starts.isEmpty())
    }

    @Test
    fun gainIsClampedForwardedAndPersistedOnFinish() = runTest {
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        vm.onGainChange(9f)
        assertEquals(1.5f, commands.lastGain)
        assertEquals(1.5f, vm.uiState.value.gain)
        assertEquals(null, settings.savedGain)
        vm.onGainChangeFinished()
        assertEquals(1.5f, settings.savedGain)
    }
}
