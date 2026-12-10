package com.example.bluetoothmicrophone.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRouting
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.bluetoothmicrophone.routing.AudioDeviceRef
import com.example.bluetoothmicrophone.routing.RouteCheck
import com.example.bluetoothmicrophone.routing.RouteVerifier
import com.example.bluetoothmicrophone.routing.RoutedDevices
import com.example.bluetoothmicrophone.routing.toRef
import com.example.bluetoothmicrophone.session.SessionError
import java.util.concurrent.locks.LockSupport

/**
 * AudioRecord (built-in MIC, PCM16 mono) -> gain/RMS -> AudioTrack (MODE_STREAM, USAGE_MEDIA,
 * CONTENT_TYPE_SPEECH) on a dedicated high-priority worker thread.
 *
 * Voice output starts muted: silence is written until [setVoiceEnabled] confirms the actual
 * output route. Routing callbacks re-check the output and mute immediately on a mismatch, before
 * the session controller is notified. OS routing changes are asynchronous, so a few milliseconds
 * of audio may still reach a new route before the callback runs; no zero-leak guarantee exists.
 */
class AndroidAudioEngine(
    private val context: Context,
    private val audioManager: AudioManager,
) : AudioEngine {

    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())

    // Guarded by lock.
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private var worker: Thread? = null
    private var workerExited = true
    private var releaseOnWorkerExit = false
    private var selectedOutput: AudioDeviceRef? = null
    private var listener: EngineListener? = null
    private var recordRoutingListener: AudioRouting.OnRoutingChangedListener? = null
    private var trackRoutingListener: AudioRouting.OnRoutingChangedListener? = null

    @Volatile private var running = false
    @Volatile private var voiceEnabled = false
    @Volatile private var gain = PcmProcessor.DEFAULT_GAIN

    override fun start(config: EngineConfig, listener: EngineListener): EngineStartResult {
        synchronized(lock) {
            check(record == null && track == null && workerExited) { "engine already started" }
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return EngineStartResult.Failed(SessionError.PermissionMissing)
        }
        voiceEnabled = false
        gain = PcmProcessor.clampGain(config.gain)

        var lastError: SessionError = SessionError.CaptureInitFailed("no supported sample rate")
        for (rate in SAMPLE_RATES) {
            when (val opened = open(rate, config)) {
                is Opened.Ok -> return launch(opened, config, listener)
                is Opened.Unsupported -> lastError = opened.error
            }
        }
        return EngineStartResult.Failed(lastError)
    }

    private sealed interface Opened {
        class Ok(val record: AudioRecord, val track: AudioTrack, val format: StreamFormat) : Opened
        class Unsupported(val error: SessionError) : Opened
    }

    @Suppress("MissingPermission") // Checked in start() before open() is called.
    private fun open(rate: Int, config: EngineConfig): Opened {
        val recordMin = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val trackMin = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (recordMin <= 0) return Opened.Unsupported(SessionError.CaptureInitFailed("rate $rate min=$recordMin"))
        if (trackMin <= 0) return Opened.Unsupported(SessionError.PlaybackInitFailed("rate $rate min=$trackMin"))

        val recordBytes = PcmProcessor.alignToFrame(recordMin * BUFFER_MULTIPLIER, BYTES_PER_FRAME)
        val trackBytes = PcmProcessor.alignToFrame(trackMin * BUFFER_MULTIPLIER, BYTES_PER_FRAME)
        val chunkFrames = (rate * CHUNK_MS / 1000).coerceAtMost(recordBytes / BYTES_PER_FRAME)

        var newRecord: AudioRecord? = null
        var newTrack: AudioTrack? = null
        try {
            newRecord = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(recordBytes)
                .build()
            if (newRecord.state != AudioRecord.STATE_INITIALIZED) {
                newRecord.release()
                return Opened.Unsupported(SessionError.CaptureInitFailed("record not initialized at $rate"))
            }
            newTrack = AudioTrack.Builder()
                .setAudioAttributes(SessionAudioAttributes.ATTRIBUTES)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(trackBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            if (newTrack.state != AudioTrack.STATE_INITIALIZED) {
                newTrack.release()
                newRecord.release()
                return Opened.Unsupported(SessionError.PlaybackInitFailed("track not initialized at $rate"))
            }
        } catch (e: Exception) {
            quietly { newTrack?.release() }
            quietly { newRecord?.release() }
            val detail = "${e.javaClass.simpleName} at $rate"
            // The record is built first, so a missing record means capture failed; otherwise playback did.
            return if (newRecord == null) {
                Opened.Unsupported(SessionError.CaptureInitFailed(detail))
            } else {
                Opened.Unsupported(SessionError.PlaybackInitFailed(detail))
            }
        }

        val micInfo = config.input?.let { findDevice(it, AudioManager.GET_DEVICES_INPUTS) }
        val outInfo = findDevice(config.output, AudioManager.GET_DEVICES_OUTPUTS)
        val prefIn = micInfo != null && newRecord.setPreferredDevice(micInfo)
        val prefOut = outInfo != null && newTrack.setPreferredDevice(outInfo)

        val format = StreamFormat(
            sampleRate = rate,
            channelCount = 1,
            encoding = "PCM16",
            chunkFrames = chunkFrames,
            recordMinBufferBytes = recordMin,
            recordBufferBytes = recordBytes,
            trackMinBufferBytes = trackMin,
            trackBufferBytes = trackBytes,
            preferredInputAccepted = prefIn,
            preferredOutputAccepted = prefOut,
        )
        return Opened.Ok(newRecord, newTrack, format)
    }

    private fun launch(opened: Opened.Ok, config: EngineConfig, listener: EngineListener): EngineStartResult {
        val rec = opened.record
        val trk = opened.track
        synchronized(lock) {
            record = rec
            track = trk
            selectedOutput = config.output
            this.listener = listener
        }
        try {
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                stop()
                return EngineStartResult.Failed(SessionError.CaptureInitFailed("recording did not start"))
            }
            trk.play()
            if (trk.playState != AudioTrack.PLAYSTATE_PLAYING) {
                stop()
                return EngineStartResult.Failed(SessionError.PlaybackInitFailed("playback did not start"))
            }
        } catch (e: Exception) {
            stop()
            return EngineStartResult.Failed(SessionError.CaptureInitFailed(e.javaClass.simpleName))
        }

        val routingListener = AudioRouting.OnRoutingChangedListener { onRoutingChanged() }
        rec.addOnRoutingChangedListener(routingListener, mainHandler)
        trk.addOnRoutingChangedListener(routingListener, mainHandler)

        running = true
        val thread = Thread({ workerLoop(rec, trk, opened.format, listener) }, "mic-audio-worker")
        synchronized(lock) {
            recordRoutingListener = routingListener
            trackRoutingListener = routingListener
            worker = thread
            workerExited = false
            releaseOnWorkerExit = false
        }
        thread.start()
        Log.i(TAG, "started ${AudioDiagnostics.describe(opened.format, EngineStats.ZERO)}")
        return EngineStartResult.Started(opened.format)
    }

    private fun onRoutingChanged() {
        val (routes, target) = synchronized(lock) {
            val selected = selectedOutput ?: return
            val routes = currentRoutes()
            // Check and mute atomically with setVoiceEnabled(true): fail closed before reporting.
            if (RouteVerifier.checkOutput(selected, routes.output) != RouteCheck.Ok && voiceEnabled) {
                voiceEnabled = false
                Log.w(TAG, "output route changed to ${routes.output?.kind}; voice muted")
            }
            routes to listener
        }
        target?.onRoutesChanged(routes)
    }

    override fun currentRoutes(): RoutedDevices = synchronized(lock) {
        if (!running && worker == null) return RoutedDevices.NONE
        val input = runCatching { record?.routedDevice?.toRef() }.getOrNull()
        val output = runCatching { track?.routedDevice?.toRef() }.getOrNull()
        RoutedDevices(input, output)
    }

    override fun setVoiceEnabled(enabled: Boolean): Boolean {
        if (!enabled) {
            voiceEnabled = false
            return true
        }
        synchronized(lock) {
            val selected = selectedOutput ?: return false
            val routes = currentRoutes()
            if (!running ||
                RouteVerifier.checkOutput(selected, routes.output) != RouteCheck.Ok ||
                RouteVerifier.checkInput(routes.input) != RouteCheck.Ok
            ) {
                return false
            }
            voiceEnabled = true
            return true
        }
    }

    override fun setGain(gain: Float) {
        this.gain = PcmProcessor.clampGain(gain)
    }

    private fun workerLoop(rec: AudioRecord, trk: AudioTrack, format: StreamFormat, listener: EngineListener) {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buffer = ShortArray(format.chunkFrames) // Preallocated; no allocations below.
            var readErrors = 0
            var writeErrors = 0
            var stalledWrites = 0
            var zeroReads = 0
            var clipped = 0L
            var frames = 0L
            var level = 0f
            var lastPublish = 0L
            var failure: SessionError? = null

            loop@ while (running) {
                val read = rec.read(buffer, 0, buffer.size)
                if (!running) break
                if (read < 0) {
                    readErrors++
                    if (read == AudioRecord.ERROR_DEAD_OBJECT || readErrors > MAX_CONSECUTIVE_ERRORS) {
                        failure = SessionError.WorkerError("read error $read")
                        break
                    }
                    LockSupport.parkNanos(RETRY_PARK_NANOS)
                    continue
                }
                if (read == 0) {
                    if (++zeroReads > MAX_ZERO_PROGRESS) {
                        failure = SessionError.WorkerError("capture stalled")
                        break
                    }
                    LockSupport.parkNanos(RETRY_PARK_NANOS)
                    continue
                }
                zeroReads = 0
                readErrors = 0

                clipped += PcmProcessor.applyGain(buffer, read, gain)
                level = PcmProcessor.rms(buffer, read)
                if (!voiceEnabled) PcmProcessor.fillSilence(buffer, read)

                var offset = 0
                var stalls = 0
                while (offset < read && running) {
                    val written = trk.write(buffer, offset, read - offset)
                    when {
                        written > 0 -> {
                            offset += written
                            stalls = 0
                        }
                        written == 0 -> {
                            stalledWrites++
                            if (++stalls > MAX_ZERO_PROGRESS) {
                                failure = SessionError.WorkerError("playback stalled")
                                break@loop
                            }
                            LockSupport.parkNanos(RETRY_PARK_NANOS)
                        }
                        else -> {
                            writeErrors++
                            if (written == AudioTrack.ERROR_DEAD_OBJECT || writeErrors > MAX_CONSECUTIVE_ERRORS) {
                                failure = SessionError.WorkerError("write error $written")
                                break@loop
                            }
                            break // Drop the rest of this chunk.
                        }
                    }
                }
                frames += offset

                val now = SystemClock.elapsedRealtime()
                if (now - lastPublish >= PUBLISH_INTERVAL_MS) {
                    lastPublish = now
                    listener.onStats(
                        EngineStats(
                            level = level,
                            clippedSamples = clipped,
                            underruns = trk.underrunCount,
                            readErrors = readErrors,
                            writeErrors = writeErrors,
                            stalledWrites = stalledWrites,
                            framesStreamed = frames,
                        ),
                    )
                }
            }
            if (failure != null && running) {
                voiceEnabled = false
                Log.w(TAG, "worker failure: $failure")
                listener.onError(failure)
            }
        } catch (e: Exception) {
            voiceEnabled = false
            if (running) listener.onError(SessionError.WorkerError(e.javaClass.simpleName))
        } finally {
            val releaseNow = synchronized(lock) {
                workerExited = true
                releaseOnWorkerExit
            }
            if (releaseNow) releaseStreams(rec, trk)
        }
    }

    override fun stop() {
        voiceEnabled = false
        running = false
        val (rec, trk, thread) = synchronized(lock) { Triple(record, track, worker) }
        // Unblock blocking I/O; the worker sees running=false and exits.
        quietly { rec?.stop() }
        quietly {
            trk?.pause()
            trk?.flush()
        }
        if (thread != null && thread !== Thread.currentThread()) {
            quietly { thread.join(JOIN_TIMEOUT_MS) }
        }
        val routingListeners = synchronized(lock) {
            Pair(recordRoutingListener, trackRoutingListener).also {
                recordRoutingListener = null
                trackRoutingListener = null
            }
        }
        routingListeners.first?.let { l -> quietly { rec?.removeOnRoutingChangedListener(l) } }
        routingListeners.second?.let { l -> quietly { trk?.removeOnRoutingChangedListener(l) } }

        val releaseNow = synchronized(lock) {
            val exited = workerExited || thread == null
            if (!exited) releaseOnWorkerExit = true // Recovery: worker releases on exit; never concurrently.
            record = null
            track = null
            worker = null
            listener = null
            selectedOutput = null
            if (thread == null) workerExited = true
            exited
        }
        if (releaseNow) {
            releaseStreams(rec, trk)
        } else {
            Log.w(TAG, "worker did not exit within ${JOIN_TIMEOUT_MS}ms; release deferred to worker")
        }
    }

    private fun releaseStreams(rec: AudioRecord?, trk: AudioTrack?) {
        quietly { rec?.release() }
        quietly { trk?.release() }
    }

    private fun findDevice(ref: AudioDeviceRef, flags: Int): AudioDeviceInfo? =
        audioManager.getDevices(flags).firstOrNull { it.id == ref.id }

    /** Best-effort cleanup call: failures during teardown must not prevent later cleanup steps. */
    private inline fun quietly(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Log.w(TAG, "cleanup step failed: ${e.javaClass.simpleName}")
        }
    }

    private companion object {
        const val TAG = "AudioEngine"
        val SAMPLE_RATES = intArrayOf(48_000, 44_100)
        const val BYTES_PER_FRAME = 2 // PCM16 mono
        const val BUFFER_MULTIPLIER = 2
        const val CHUNK_MS = 10
        const val PUBLISH_INTERVAL_MS = 100L
        const val MAX_CONSECUTIVE_ERRORS = 20
        const val MAX_ZERO_PROGRESS = 200
        const val RETRY_PARK_NANOS = 2_000_000L
        const val JOIN_TIMEOUT_MS = 1_000L
    }
}
