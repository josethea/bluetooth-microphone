package com.example.bluetoothmicrophone.session

import com.example.bluetoothmicrophone.audio.AudioEngine
import com.example.bluetoothmicrophone.audio.AudioFocusController
import com.example.bluetoothmicrophone.audio.EngineConfig
import com.example.bluetoothmicrophone.audio.EngineListener
import com.example.bluetoothmicrophone.audio.EngineStartResult
import com.example.bluetoothmicrophone.audio.FocusChange
import com.example.bluetoothmicrophone.audio.FocusResult
import com.example.bluetoothmicrophone.audio.StreamFormat
import com.example.bluetoothmicrophone.routing.AudioDeviceRef
import com.example.bluetoothmicrophone.routing.AudioRouteMonitor
import com.example.bluetoothmicrophone.routing.DeviceKind
import com.example.bluetoothmicrophone.routing.RouteCheck
import com.example.bluetoothmicrophone.routing.RouteVerifier
import com.example.bluetoothmicrophone.routing.RoutedDevices
import kotlinx.coroutines.flow.MutableStateFlow

val SPEAKER = AudioDeviceRef(id = 10, kind = DeviceKind.BLUETOOTH_A2DP, name = "Speaker A")
val SPEAKER_B = AudioDeviceRef(id = 11, kind = DeviceKind.BLUETOOTH_A2DP, name = "Speaker B")
val MIC = AudioDeviceRef(id = 1, kind = DeviceKind.BUILTIN_MIC, name = "")
val PHONE_SPEAKER = AudioDeviceRef(id = 2, kind = DeviceKind.BUILTIN_SPEAKER, name = "")

val TEST_FORMAT = StreamFormat(
    sampleRate = 48_000, channelCount = 1, encoding = "PCM16", chunkFrames = 480,
    recordMinBufferBytes = 3840, recordBufferBytes = 7680, trackMinBufferBytes = 3840, trackBufferBytes = 7680,
    preferredInputAccepted = true, preferredOutputAccepted = true,
)

/** Shared call log to assert ordering across fakes. */
class CallLog {
    val calls = mutableListOf<String>()
    fun add(call: String) {
        calls += call
    }
}

class FakeAudioEngine(private val log: CallLog) : AudioEngine {
    var startResult: EngineStartResult = EngineStartResult.Started(TEST_FORMAT)
    /** Routes the fake reports once started. */
    var routes: RoutedDevices = RoutedDevices(MIC, SPEAKER)
    var startCount = 0
    var stopCount = 0
    var running = false
        private set
    var voiceEnabled = false
        private set
    var everVoiceEnabled = false
        private set
    var lastConfig: EngineConfig? = null
    var listener: EngineListener? = null
    var lastGain = 1f

    override fun start(config: EngineConfig, listener: EngineListener): EngineStartResult {
        check(!running) { "engine started twice without stop" }
        startCount++
        log.add("engine.start")
        lastConfig = config
        this.listener = listener
        voiceEnabled = false
        val result = startResult
        running = result is EngineStartResult.Started
        return result
    }

    override fun currentRoutes(): RoutedDevices = if (running) routes else RoutedDevices.NONE

    override fun setVoiceEnabled(enabled: Boolean): Boolean {
        if (!enabled) {
            voiceEnabled = false
            return true
        }
        val output = lastConfig?.output ?: return false
        val ok = running &&
            RouteVerifier.checkOutput(output, routes.output) == RouteCheck.Ok &&
            RouteVerifier.checkInput(routes.input) == RouteCheck.Ok
        if (ok) {
            voiceEnabled = true
            everVoiceEnabled = true
        }
        return ok
    }

    override fun setGain(gain: Float) {
        lastGain = gain
    }

    override fun stop() {
        stopCount++
        log.add("engine.stop")
        running = false
        voiceEnabled = false
    }
}

class FakeFocusController(private val log: CallLog) : AudioFocusController {
    var result = FocusResult.GRANTED
    var requestCount = 0
    var abandonCount = 0
    var held = false
    var onChange: ((FocusChange) -> Unit)? = null

    override fun request(onChange: (FocusChange) -> Unit): FocusResult {
        requestCount++
        log.add("focus.request")
        this.onChange = onChange
        held = result == FocusResult.GRANTED
        return result
    }

    override fun abandon() {
        if (held) log.add("focus.abandon")
        abandonCount++
        held = false
    }
}

class FakeRouteMonitor(initial: List<AudioDeviceRef> = listOf(SPEAKER)) : AudioRouteMonitor {
    override val outputs = MutableStateFlow(initial)
    var mic: AudioDeviceRef? = MIC
    override fun builtInMic(): AudioDeviceRef? = mic
}
