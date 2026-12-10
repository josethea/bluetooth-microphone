package com.example.bluetoothmicrophone.session

import com.example.bluetoothmicrophone.audio.EngineStartResult
import com.example.bluetoothmicrophone.audio.FocusChange
import com.example.bluetoothmicrophone.audio.FocusResult
import com.example.bluetoothmicrophone.routing.MismatchReason
import com.example.bluetoothmicrophone.routing.RoutedDevices
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionControllerTest {

    private val log = CallLog()
    private val engine = FakeAudioEngine(log)
    private val focus = FakeFocusController(log)
    private val routes = FakeRouteMonitor()
    private var permission = true
    private var musicActive: Boolean? = true

    private fun TestScope.controller(timing: SessionTiming = SessionTiming()): SessionController =
        SessionController(
            scope = backgroundScope,
            engine = engine,
            focus = focus,
            routes = routes,
            musicProbe = { log.add("music.sample"); musicActive },
            hasRecordPermission = { permission },
            wallClockMillis = { 1_000L },
            blockingDispatcher = StandardTestDispatcher(testScheduler),
            timing = timing,
        ).also { runCurrent() }

    private val SessionController.state get() = snapshot.value.state

    @Test
    fun startStreamsOnlyAfterRoutesVerified() = runTest {
        val c = controller()
        engine.routes = RoutedDevices.NONE
        c.start(SPEAKER.id, 1f)
        runCurrent()
        assertEquals(SessionState.Starting, c.state)
        assertFalse("voice must stay muted until routes are confirmed", engine.voiceEnabled)

        engine.routes = RoutedDevices(MIC, SPEAKER)
        advanceTimeBy(100)
        runCurrent()
        assertEquals(SessionState.Streaming, c.state)
        assertTrue(engine.voiceEnabled)
        assertTrue(c.snapshot.value.routesVerified)
        assertEquals(SPEAKER, c.snapshot.value.actualOutput)
        assertEquals(FocusStatus.GRANTED, c.snapshot.value.focus)
    }

    @Test
    fun musicHintIsSampledBeforeFocusAndFocusBeforeEngine() = runTest {
        val c = controller()
        musicActive = false // The hint never gates the focus request.
        c.start(SPEAKER.id, 1f)
        runCurrent()
        assertEquals(listOf("music.sample", "focus.request", "engine.start"), log.calls.take(3))
        assertEquals(MusicHint(false, 1_000L), c.snapshot.value.musicHint)
        assertEquals(SessionState.Streaming, c.state)
    }

    @Test
    fun startUsesBuiltInMicAndSelectedOutput() = runTest {
        routes.outputs.value = listOf(SPEAKER, SPEAKER_B)
        engine.routes = RoutedDevices(MIC, SPEAKER_B)
        val c = controller()
        c.start(SPEAKER_B.id, 1.2f)
        runCurrent()
        assertEquals(SPEAKER_B, engine.lastConfig?.output)
        assertEquals(MIC, engine.lastConfig?.input)
        assertEquals(1.2f, engine.lastConfig?.gain)
        assertEquals(SessionState.Streaming, c.state)
    }

    @Test
    fun duplicateStartIsIgnored() = runTest {
        val c = controller()
        c.start(SPEAKER.id, 1f)
        c.start(SPEAKER.id, 1f)
        runCurrent()
        c.start(SPEAKER.id, 1f)
        runCurrent()
        assertEquals(1, engine.startCount)
        assertEquals(1, focus.requestCount)
        assertEquals(SessionState.Streaming, c.state)
    }

    @Test
    fun stopIsIdempotent() = runTest {
        val c = controller()
        val ended = mutableListOf<Long>()
        backgroundScope.launch { c.sessionEnded.collect { ended += it } }
        c.start(SPEAKER.id, 1f)
        runCurrent()
        c.stop()
        c.stop()
        runCurrent()
        c.stop()
        runCurrent()
        assertEquals(SessionState.Idle, c.state)
        assertEquals(1, engine.stopCount)
        assertFalse(engine.running)
        assertFalse(focus.held)
        assertEquals(FocusStatus.RELEASED, c.snapshot.value.focus)
        assertEquals(listOf(1L), ended)
        assertFalse(c.isBusyOrPending())
    }

    @Test
    fun stopWhileStartingReleasesEverything() = runTest {
        val c = controller()
        engine.routes = RoutedDevices.NONE
        c.start(SPEAKER.id, 1f)
        runCurrent()
        assertEquals(SessionState.Starting, c.state)
        c.stop()
        runCurrent()
        assertEquals(SessionState.Idle, c.state)
        assertFalse(engine.running)
        assertFalse(focus.held)
        assertFalse(engine.everVoiceEnabled)
    }

    @Test
    fun focusDeniedNeverStartsEngine() = runTest {
        val c = controller()
        focus.result = FocusResult.DENIED
        c.start(SPEAKER.id, 1f)
        runCurrent()
        assertEquals(SessionState.Error(SessionError.FocusDenied), c.state)
        assertEquals(0, engine.startCount)
        assertEquals(FocusStatus.DENIED, c.snapshot.value.focus)
    }

    @Test
    fun canDuckFocusLossStopsAndNeverResumes() = runTest {
        val c = controller()
        c.start(SPEAKER.id, 1f)
        runCurrent()
        focus.onChange!!(FocusChange.LOSS_TRANSIENT_CAN_DUCK)
        runCurrent()
        assertEquals(SessionState.Error(SessionError.FocusLost(FocusChange.LOSS_TRANSIENT_CAN_DUCK)), c.state)
        assertFalse(engine.running)
        assertFalse(focus.held)

        // A later GAIN (or any amount of time) must not restart capture.
        focus.onChange!!(FocusChange.GAIN)
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(1, engine.startCount)
        assertTrue(c.state is SessionState.Error)
    }

    @Test
    fun transientAndPermanentFocusLossBothStop() = runTest {
        for (change in listOf(FocusChange.LOSS_TRANSIENT, FocusChange.LOSS)) {
            val c = controller()
            c.start(SPEAKER.id, 1f)
            runCurrent()
            focus.onChange!!(change)
            runCurrent()
            assertEquals(SessionState.Error(SessionError.FocusLost(change)), c.state)
            assertFalse(engine.running)
        }
    }

    @Test
    fun speakerDisconnectStopsSession() = runTest {
        val c = controller()
        c.start(SPEAKER.id, 1f)
        runCurrent()
        routes.outputs.value = emptyList()
        runCurrent()
        assertEquals(SessionState.Error(SessionError.RouteLost), c.state)
        assertFalse(engine.running)
        assertFalse(engine.voiceEnabled)
        assertFalse(focus.held)
    }

    @Test
    fun routeChangeToPhoneSpeakerStopsImmediately() = runTest {
        val c = controller()
        c.start(SPEAKER.id, 1f)
        runCurrent()
        assertEquals(SessionState.Streaming, c.state)
        engine.routes = RoutedDevices(MIC, PHONE_SPEAKER)
        engine.listener!!.onRoutesChanged(engine.routes)
        runCurrent()
        assertEquals(
            SessionState.Error(SessionError.RouteUnexpected(MismatchReason.OUTPUT_NOT_BLUETOOTH)),
            c.state,
        )
        assertFalse(engine.voiceEnabled)
        assertFalse(engine.running)
    }

    @Test
    fun periodicRouteCheckCatchesChangeWithoutCallback() = runTest {
        val c = controller()
        c.start(SPEAKER.id, 1f)
        runCurrent()
        engine.routes = RoutedDevices(MIC, SPEAKER_B) // different Bluetooth device, no callback
        advanceTimeBy(300)
        runCurrent()
        assertEquals(
            SessionState.Error(SessionError.RouteUnexpected(MismatchReason.OUTPUT_DIFFERENT_DEVICE)),
            c.state,
        )
    }

    @Test
    fun unverifiedRouteTimesOutWithoutEverEnablingVoice() = runTest {
        val c = controller(SessionTiming(routeVerifyTimeoutMs = 1_000))
        engine.routes = RoutedDevices(MIC, PHONE_SPEAKER)
        c.start(SPEAKER.id, 1f)
        runCurrent()
        advanceTimeBy(900)
        runCurrent()
        assertEquals(SessionState.Starting, c.state)
        advanceTimeBy(200)
        runCurrent()
        assertEquals(
            SessionState.Error(SessionError.RouteUnverified(MismatchReason.OUTPUT_NOT_BLUETOOTH)),
            c.state,
        )
        assertFalse(engine.everVoiceEnabled)
        assertFalse(engine.running)
        assertFalse(focus.held)
    }

    @Test
    fun nonBuiltInInputIsRejected() = runTest {
        val c = controller(SessionTiming(routeVerifyTimeoutMs = 500))
        engine.routes = RoutedDevices(PHONE_SPEAKER.copy(kind = com.example.bluetoothmicrophone.routing.DeviceKind.USB), SPEAKER)
        c.start(SPEAKER.id, 1f)
        advanceTimeBy(600)
        runCurrent()
        assertEquals(
            SessionState.Error(SessionError.RouteUnverified(MismatchReason.INPUT_NOT_BUILT_IN)),
            c.state,
        )
        assertFalse(engine.everVoiceEnabled)
    }

    @Test
    fun engineInitFailureReleasesFocus() = runTest {
        val c = controller()
        engine.startResult = EngineStartResult.Failed(SessionError.CaptureInitFailed("test"))
        c.start(SPEAKER.id, 1f)
        runCurrent()
        assertEquals(SessionState.Error(SessionError.CaptureInitFailed("test")), c.state)
        assertFalse(focus.held)
        assertTrue("stop must be safe after partial init", engine.stopCount >= 1)
        assertEquals(FocusStatus.RELEASED, c.snapshot.value.focus)
    }

    @Test
    fun workerErrorStopsSession() = runTest {
        val c = controller()
        c.start(SPEAKER.id, 1f)
        runCurrent()
        engine.listener!!.onError(SessionError.WorkerError("read error -6"))
        runCurrent()
        assertEquals(SessionState.Error(SessionError.WorkerError("read error -6")), c.state)
        assertFalse(engine.running)
    }

    @Test
    fun staleCallbacksFromPreviousSessionAreIgnored() = runTest {
        val c = controller()
        c.start(SPEAKER.id, 1f)
        runCurrent()
        val oldFocus = focus.onChange!!
        val oldListener = engine.listener!!
        c.stop()
        runCurrent()

        c.start(SPEAKER.id, 1f)
        runCurrent()
        assertEquals(SessionState.Streaming, c.state)

        oldFocus(FocusChange.LOSS)
        oldListener.onError(SessionError.WorkerError("stale"))
        oldListener.onRoutesChanged(RoutedDevices(MIC, PHONE_SPEAKER))
        oldListener.onStats(com.example.bluetoothmicrophone.audio.EngineStats(level = 0.9f))
        runCurrent()
        assertEquals(SessionState.Streaming, c.state)
        assertEquals(0f, c.liveStats.value.level)
        assertEquals(2, engine.startCount)
    }

    @Test
    fun missingPermissionFailsBeforeAnyResource() = runTest {
        val c = controller()
        permission = false
        c.start(SPEAKER.id, 1f)
        runCurrent()
        assertEquals(SessionState.Error(SessionError.PermissionMissing), c.state)
        assertEquals(0, focus.requestCount)
        assertEquals(0, engine.startCount)
    }

    @Test
    fun noBluetoothOutputFailsBeforeAnyResource() = runTest {
        routes.outputs.value = emptyList()
        val c = controller()
        c.start(null, 1f)
        runCurrent()
        assertEquals(SessionState.Error(SessionError.NoOutput), c.state)
        assertEquals(0, focus.requestCount)
        assertEquals(0, engine.startCount)
    }

    @Test
    fun selectedOutputThatVanishedIsNotSubstituted() = runTest {
        val c = controller()
        c.start(SPEAKER_B.id, 1f) // only SPEAKER is connected
        runCurrent()
        assertEquals(SessionState.Error(SessionError.NoOutput), c.state)
        assertEquals(0, engine.startCount)
    }

    @Test
    fun errorRequiresExplicitRetryAndStopClearsIt() = runTest {
        val c = controller()
        focus.result = FocusResult.DENIED
        c.start(SPEAKER.id, 1f)
        runCurrent()
        assertTrue(c.state is SessionState.Error)
        advanceTimeBy(5_000)
        runCurrent()
        assertTrue(c.state is SessionState.Error) // no automatic retry

        c.stop()
        runCurrent()
        assertEquals(SessionState.Idle, c.state)

        focus.result = FocusResult.GRANTED
        c.start(SPEAKER.id, 1f)
        runCurrent()
        assertEquals(SessionState.Streaming, c.state)
    }

    @Test
    fun twentyStartStopCyclesLeaveNothingRunning() = runTest {
        val c = controller()
        repeat(20) {
            c.start(SPEAKER.id, 1f)
            runCurrent()
            assertEquals(SessionState.Streaming, c.state)
            c.stop()
            runCurrent()
            assertEquals(SessionState.Idle, c.state)
        }
        assertEquals(20, engine.startCount)
        assertEquals(20, engine.stopCount)
        assertEquals(20, focus.requestCount)
        assertFalse(engine.running)
        assertFalse(focus.held)
        assertEquals(20L, c.snapshot.value.sessionId)
    }

    @Test
    fun rapidCommandsAreSerialised() = runTest {
        val c = controller()
        repeat(10) {
            c.start(SPEAKER.id, 1f)
            c.stop()
        }
        runCurrent()
        assertEquals(SessionState.Idle, c.state)
        assertFalse(engine.running)
        assertFalse(focus.held)
        assertEquals(engine.startCount, engine.stopCount)
    }

    @Test
    fun pendingStartIsReportedAsBusy() = runTest {
        val c = controller()
        c.start(SPEAKER.id, 1f)
        assertTrue(c.isBusyOrPending())
        runCurrent()
        assertTrue(c.isBusyOrPending())
        c.stop()
        runCurrent()
        assertFalse(c.isBusyOrPending())
    }

    @Test
    fun serviceDestroyedStopsWithError() = runTest {
        val c = controller()
        c.start(SPEAKER.id, 1f)
        runCurrent()
        c.stopWithError(SessionError.ServiceDestroyed)
        runCurrent()
        assertEquals(SessionState.Error(SessionError.ServiceDestroyed), c.state)
        assertFalse(engine.running)
        assertFalse(focus.held)
    }

    @Test
    fun startBlockedIsReportedWithoutResources() = runTest {
        val c = controller()
        c.reportStartBlocked(SessionError.ServiceStartBlocked("test"))
        runCurrent()
        assertEquals(SessionState.Error(SessionError.ServiceStartBlocked("test")), c.state)
        assertEquals(0, engine.startCount)
        assertNull(c.snapshot.value.selectedOutput)
    }

    @Test
    fun gainIsClampedBeforeReachingEngine() = runTest {
        val c = controller()
        c.setGain(4f)
        assertEquals(1.5f, engine.lastGain)
        c.setGain(-1f)
        assertEquals(0f, engine.lastGain)
    }
}
