package com.example.bluetoothmicrophone.audio

/** Negotiated stream parameters; contains no audio content and no device identifiers. */
data class StreamFormat(
    val sampleRate: Int,
    val channelCount: Int,
    val encoding: String,
    val chunkFrames: Int,
    val recordMinBufferBytes: Int,
    val recordBufferBytes: Int,
    val trackMinBufferBytes: Int,
    val trackBufferBytes: Int,
    val preferredInputAccepted: Boolean,
    val preferredOutputAccepted: Boolean,
)

/** Counters published by the audio worker at a throttled rate (about 10 Hz). */
data class EngineStats(
    val level: Float = 0f,
    val clippedSamples: Long = 0,
    /** Null when the platform does not report underruns. */
    val underruns: Int? = null,
    val readErrors: Int = 0,
    val writeErrors: Int = 0,
    val stalledWrites: Int = 0,
    val framesStreamed: Long = 0,
) {
    companion object {
        val ZERO = EngineStats()
    }
}

object AudioDiagnostics {
    /** Log-safe description: counters and format only, never samples, names or addresses. */
    fun describe(format: StreamFormat?, stats: EngineStats): String = buildString {
        if (format == null) {
            append("format=none")
        } else {
            append("rate=").append(format.sampleRate)
            append(" ch=").append(format.channelCount)
            append(" enc=").append(format.encoding)
            append(" chunkFrames=").append(format.chunkFrames)
            append(" recBuf=").append(format.recordBufferBytes).append('/').append(format.recordMinBufferBytes)
            append(" trackBuf=").append(format.trackBufferBytes).append('/').append(format.trackMinBufferBytes)
            append(" prefIn=").append(format.preferredInputAccepted)
            append(" prefOut=").append(format.preferredOutputAccepted)
        }
        append(" frames=").append(stats.framesStreamed)
        append(" underruns=").append(stats.underruns?.toString() ?: "n/a")
        append(" readErr=").append(stats.readErrors)
        append(" writeErr=").append(stats.writeErrors)
        append(" stalls=").append(stats.stalledWrites)
        append(" clipped=").append(stats.clippedSamples)
    }
}
