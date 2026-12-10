package com.example.bluetoothmicrophone.session

import com.example.bluetoothmicrophone.audio.AudioEngine
import com.example.bluetoothmicrophone.audio.AudioFocusController
import com.example.bluetoothmicrophone.audio.EngineConfig
import com.example.bluetoothmicrophone.audio.EngineListener
import com.example.bluetoothmicrophone.audio.EngineStartResult
import com.example.bluetoothmicrophone.audio.EngineStats
import com.example.bluetoothmicrophone.audio.FocusChange
import com.example.bluetoothmicrophone.audio.FocusResult
import com.example.bluetoothmicrophone.audio.PcmProcessor
import com.example.bluetoothmicrophone.routing.AudioDeviceRef
import com.example.bluetoothmicrophone.routing.AudioRouteMonitor
import com.example.bluetoothmicrophone.routing.RouteCheck
import com.example.bluetoothmicrophone.routing.RouteVerifier
import com.example.bluetoothmicrophone.routing.RoutedDevices
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun interface MusicActivityProbe {
    /** Best-effort hint; null if unavailable. */
    fun isMusicActive(): Boolean?
}

fun interface SessionLogger {
    fun log(message: String)

    companion object {
        val NONE = SessionLogger { }
    }
}

data class SessionTiming(
    /** Startup grace period for confirming both actual routes. */
    val routeVerifyTimeoutMs: Long = 2_000,
    val routePollStartingMs: Long = 50,
    val routePollStreamingMs: Long = 250,
)

/** Read-only view of the session used by the UI layer. */
interface SessionStateSource {
    val snapshot: StateFlow<SessionSnapshot>
    val liveStats: StateFlow<EngineStats>
}

/**
 * Owns the session state machine and cleanup orchestration:
 * `Idle -> Starting -> Streaming -> Stopping -> Idle|Error`.
 *
 * All commands and callbacks are funnelled through a single event queue processed by one
 * coroutine, so transitions are serialised and resources are never released concurrently.
 * Every platform callback carries the generation of the session that registered it; callbacks
 * from an older generation are ignored. The controller never restarts a session on its own.
 */
class SessionController(
    private val scope: CoroutineScope,
    private val engine: AudioEngine,
    private val focus: AudioFocusController,
    private val routes: AudioRouteMonitor,
    private val musicProbe: MusicActivityProbe,
    private val hasRecordPermission: () -> Boolean,
    private val wallClockMillis: () -> Long,
    private val blockingDispatcher: CoroutineDispatcher,
    private val timing: SessionTiming = SessionTiming(),
    private val logger: SessionLogger = SessionLogger.NONE,
) : SessionStateSource {

    private sealed interface Event {
        data class Start(val outputId: Int?, val gain: Float) : Event
        data class Stop(val reason: SessionError?) : Event
        data class StartBlocked(val error: SessionError) : Event
        data class Focus(val generation: Long, val change: FocusChange) : Event
        data class Routes(val generation: Long, val routes: RoutedDevices?) : Event
        data class EngineFailure(val generation: Long, val error: SessionError) : Event
        data class VerifyTimeout(val generation: Long) : Event
        data class Outputs(val outputs: List<AudioDeviceRef>) : Event
    }

    private val events = Channel<Event>(Channel.UNLIMITED)
    private val pendingStarts = AtomicInteger(0)

    private val _snapshot = MutableStateFlow(SessionSnapshot())
    override val snapshot: StateFlow<SessionSnapshot> = _snapshot.asStateFlow()

    private val _liveStats = MutableStateFlow(EngineStats.ZERO)
    override val liveStats: StateFlow<EngineStats> = _liveStats.asStateFlow()

    private val _sessionEnded = MutableSharedFlow<Long>(extraBufferCapacity = 16)
    /** Emits the session id each time a session (or a rejected start) reaches Idle/Error. */
    val sessionEnded: SharedFlow<Long> = _sessionEnded.asSharedFlow()

    /** Generation of the current session; read from audio/callback threads. */
    @Volatile
    private var generation = 0L
    private var verificationJobs: List<Job> = emptyList()
    private var lastRouteCheck: Pair<RouteCheck, RouteCheck>? = null

    init {
        scope.launch {
            for (event in events) {
                try {
                    handle(event)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.log("event handling failed: ${e.javaClass.simpleName}")
                    if (_snapshot.value.state.isActive) teardown(SessionError.WorkerError(e.javaClass.simpleName))
                }
            }
        }
        scope.launch { routes.outputs.collect { events.send(Event.Outputs(it)) } }
    }

    // ---- Commands (thread-safe, non-blocking) ----

    fun start(outputId: Int?, gain: Float) {
        pendingStarts.incrementAndGet()
        if (events.trySend(Event.Start(outputId, gain)).isFailure) pendingStarts.decrementAndGet()
    }

    /** Explicit stop. Idempotent; from Error it clears the error back to Idle. */
    fun stop() {
        events.trySend(Event.Stop(null))
    }

    /** Stops an active session and records [reason] as the terminal error. */
    fun stopWithError(reason: SessionError) {
        events.trySend(Event.Stop(reason))
    }

    /** Reports that the foreground service could not be started for a requested session. */
    fun reportStartBlocked(error: SessionError) {
        events.trySend(Event.StartBlocked(error))
    }

    fun setGain(gain: Float) {
        engine.setGain(PcmProcessor.clampGain(gain))
    }

    /** True while a session is active or a start command is still queued. */
    fun isBusyOrPending(): Boolean = pendingStarts.get() > 0 || _snapshot.value.state.isActive

    // ---- Event handling (single coroutine) ----

    private suspend fun handle(event: Event) {
        when (event) {
            is Event.Start -> try {
                handleStart(event)
            } finally {
                pendingStarts.decrementAndGet()
            }
            is Event.Stop -> handleStop(event.reason)
            is Event.StartBlocked -> if (!_snapshot.value.state.isActive) {
                _snapshot.update { it.copy(state = SessionState.Error(event.error)) }
                _sessionEnded.tryEmit(_snapshot.value.sessionId)
            }
            is Event.Focus -> handleFocus(event)
            is Event.Routes -> handleRoutes(event)
            is Event.EngineFailure -> if (isCurrent(event.generation)) {
                logger.log("engine failure: ${event.error}")
                teardown(event.error)
            }
            is Event.VerifyTimeout -> if (isCurrent(event.generation) && _snapshot.value.state == SessionState.Starting) {
                val reason = lastRouteCheck?.let { (out, input) ->
                    (out as? RouteCheck.Mismatch)?.reason ?: (input as? RouteCheck.Mismatch)?.reason
                }
                logger.log("route verification timed out")
                teardown(SessionError.RouteUnverified(reason))
            }
            is Event.Outputs -> handleOutputs(event.outputs)
        }
    }

    private fun isCurrent(gen: Long): Boolean = gen == generation && _snapshot.value.state.let {
        it == SessionState.Starting || it == SessionState.Streaming
    }

    private suspend fun handleStart(event: Event.Start) {
        val current = _snapshot.value.state
        if (current.isActive) {
            logger.log("start ignored: session already ${current.javaClass.simpleName}")
            return
        }
        val gen = generation + 1
        generation = gen
        lastRouteCheck = null
        _liveStats.value = EngineStats.ZERO
        _snapshot.value = SessionSnapshot(
            state = SessionState.Starting,
            sessionId = _snapshot.value.sessionId + 1,
        )
        logger.log("session starting gen=$gen")

        if (!hasRecordPermission()) return teardown(SessionError.PermissionMissing)

        val candidates = routes.outputs.value
        val output = if (event.outputId == null) {
            candidates.firstOrNull()
        } else {
            candidates.firstOrNull { it.id == event.outputId }
        } ?: return teardown(SessionError.NoOutput)

        // Hint only: sampled before our own track exists, never used to gate the focus request.
        val hint = MusicHint(runCatching { musicProbe.isMusicActive() }.getOrNull(), wallClockMillis())
        _snapshot.update { it.copy(selectedOutput = output, musicHint = hint) }
        recordFocus(FocusStatus.REQUESTED, "REQUESTED")

        val focusResult = try {
            focus.request { change -> events.trySend(Event.Focus(gen, change)) }
        } catch (e: Exception) {
            logger.log("focus request threw ${e.javaClass.simpleName}")
            FocusResult.DENIED
        }
        if (focusResult != FocusResult.GRANTED) {
            recordFocus(FocusStatus.DENIED, "DENIED")
            return teardown(SessionError.FocusDenied)
        }
        recordFocus(FocusStatus.GRANTED, "GRANTED")

        val config = EngineConfig(output = output, input = routes.builtInMic(), gain = event.gain)
        val result = try {
            withContext(blockingDispatcher) { engine.start(config, listenerFor(gen)) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EngineStartResult.Failed(SessionError.PlaybackInitFailed(e.javaClass.simpleName))
        }
        when (result) {
            is EngineStartResult.Failed -> return teardown(result.error)
            is EngineStartResult.Started -> _snapshot.update { it.copy(format = result.format) }
        }
        startVerification(gen)
    }

    private fun listenerFor(gen: Long) = object : EngineListener {
        override fun onRoutesChanged(routes: RoutedDevices) {
            events.trySend(Event.Routes(gen, routes))
        }

        override fun onStats(stats: EngineStats) {
            if (gen == generation) _liveStats.value = stats
        }

        override fun onError(error: SessionError) {
            events.trySend(Event.EngineFailure(gen, error))
        }
    }

    private fun startVerification(gen: Long) {
        val timeout = scope.launch {
            delay(timing.routeVerifyTimeoutMs)
            events.send(Event.VerifyTimeout(gen))
        }
        val poll = scope.launch {
            // Safety net alongside routing callbacks: some devices report the route without a callback.
            while (isActive) {
                events.send(Event.Routes(gen, null))
                val streaming = _snapshot.value.state == SessionState.Streaming
                delay(if (streaming) timing.routePollStreamingMs else timing.routePollStartingMs)
            }
        }
        verificationJobs = listOf(timeout, poll)
    }

    private suspend fun handleRoutes(event: Event.Routes) {
        if (!isCurrent(event.generation)) return
        val state = _snapshot.value.state
        val selected = _snapshot.value.selectedOutput ?: return teardown(SessionError.NoOutput)
        // Always re-read the live routes; callback payloads may already be stale.
        val routed = runCatching { engine.currentRoutes() }.getOrDefault(event.routes ?: RoutedDevices.NONE)
        val outCheck = RouteVerifier.checkOutput(selected, routed.output)
        val inCheck = RouteVerifier.checkInput(routed.input)
        lastRouteCheck = outCheck to inCheck
        val ok = outCheck == RouteCheck.Ok && inCheck == RouteCheck.Ok
        _snapshot.update {
            it.copy(actualOutput = routed.output, actualInput = routed.input, routesVerified = ok)
        }
        when (state) {
            SessionState.Starting -> if (ok) {
                if (engine.setVoiceEnabled(true)) {
                    verificationJobs.firstOrNull()?.cancel() // the startup timeout
                    _snapshot.update { it.copy(state = SessionState.Streaming) }
                    logger.log("routes verified; streaming")
                }
            } // Otherwise keep waiting (muted) until the bounded startup timeout.
            SessionState.Streaming -> if (!ok) {
                engine.setVoiceEnabled(false)
                val reason = (outCheck as? RouteCheck.Mismatch)?.reason ?: (inCheck as? RouteCheck.Mismatch)?.reason
                logger.log("route no longer verified: out=$outCheck in=$inCheck")
                teardown(SessionError.RouteUnexpected(reason))
            }
            else -> Unit
        }
    }

    private suspend fun handleFocus(event: Event.Focus) {
        if (event.generation != generation) return
        val state = _snapshot.value.state
        if (state != SessionState.Starting && state != SessionState.Streaming) return
        when (event.change) {
            FocusChange.GAIN -> recordFocus(FocusStatus.GRANTED, "GAIN")
            FocusChange.UNKNOWN -> recordFocus(_snapshot.value.focus, "UNKNOWN")
            FocusChange.LOSS, FocusChange.LOSS_TRANSIENT, FocusChange.LOSS_TRANSIENT_CAN_DUCK -> {
                engine.setVoiceEnabled(false)
                recordFocus(FocusStatus.LOST, event.change.name)
                teardown(SessionError.FocusLost(event.change))
            }
        }
    }

    private suspend fun handleOutputs(outputs: List<AudioDeviceRef>) {
        val snap = _snapshot.value
        if (snap.state != SessionState.Starting && snap.state != SessionState.Streaming) return
        val selected = snap.selectedOutput ?: return
        if (outputs.none { it.id == selected.id }) {
            engine.setVoiceEnabled(false)
            logger.log("selected output disconnected")
            teardown(SessionError.RouteLost)
        }
    }

    private suspend fun handleStop(reason: SessionError?) {
        val state = _snapshot.value.state
        when {
            state == SessionState.Starting || state == SessionState.Streaming -> teardown(reason)
            state is SessionState.Error && reason == null -> _snapshot.update { it.copy(state = SessionState.Idle) }
            else -> Unit // Idle or already stopping: nothing to do.
        }
    }

    /**
     * Releases everything this session may hold, in order: invalidate callbacks, silence output,
     * stop the engine (joins the worker before native release), abandon focus.
     */
    private suspend fun teardown(error: SessionError?) {
        generation += 1 // Invalidate all callbacks of the ending session.
        _snapshot.update { it.copy(state = SessionState.Stopping) }
        verificationJobs.forEach { it.cancel() }
        verificationJobs = emptyList()
        try {
            engine.setVoiceEnabled(false)
            withContext(blockingDispatcher) { engine.stop() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.log("engine stop threw ${e.javaClass.simpleName}")
        }
        try {
            focus.abandon()
        } catch (e: Exception) {
            logger.log("focus abandon threw ${e.javaClass.simpleName}")
        }
        val focusStatus = when (_snapshot.value.focus) {
            FocusStatus.GRANTED, FocusStatus.LOST, FocusStatus.REQUESTED -> FocusStatus.RELEASED
            else -> _snapshot.value.focus
        }
        if (focusStatus == FocusStatus.RELEASED) recordFocus(FocusStatus.RELEASED, "ABANDONED")
        _liveStats.value = EngineStats.ZERO
        _snapshot.update {
            it.copy(
                state = if (error == null) SessionState.Idle else SessionState.Error(error),
                actualInput = null,
                actualOutput = null,
                routesVerified = false,
                focus = focusStatus,
            )
        }
        logger.log("session ended: ${error ?: "stopped"}")
        _sessionEnded.tryEmit(_snapshot.value.sessionId)
    }

    private fun recordFocus(status: FocusStatus, label: String) {
        val transition = FocusTransition(wallClockMillis(), label)
        _snapshot.update {
            it.copy(focus = status, focusTransitions = (it.focusTransitions + transition).takeLast(MAX_TRANSITIONS))
        }
        logger.log("focus $label")
    }

    private companion object {
        const val MAX_TRANSITIONS = 12
    }
}
