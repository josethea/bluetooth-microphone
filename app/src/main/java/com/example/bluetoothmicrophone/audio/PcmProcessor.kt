package com.example.bluetoothmicrophone.audio

import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Allocation-free PCM16 helpers used on the audio worker thread.
 *
 * Gain is applied in place with hard saturation to the 16-bit range, which is the MVP's
 * clipping protection. RMS is normalised to 0..1 relative to full scale (not calibrated dB SPL).
 */
object PcmProcessor {
    const val MIN_GAIN = 0f
    const val MAX_GAIN = 1.5f
    const val DEFAULT_GAIN = 1f

    private const val FULL_SCALE = 32768.0

    fun clampGain(gain: Float): Float =
        if (gain.isNaN()) DEFAULT_GAIN else gain.coerceIn(MIN_GAIN, MAX_GAIN)

    /**
     * Multiplies the first [count] samples of [buffer] by [gain] in place.
     * Values outside the PCM16 range are saturated. Returns the number of saturated samples.
     */
    fun applyGain(buffer: ShortArray, count: Int, gain: Float): Int {
        val n = count.coerceIn(0, buffer.size)
        val g = clampGain(gain)
        if (g == 1f) return 0
        var clipped = 0
        for (i in 0 until n) {
            val scaled = (buffer[i] * g).roundToInt()
            val bounded = when {
                scaled > Short.MAX_VALUE -> { clipped++; Short.MAX_VALUE.toInt() }
                scaled < Short.MIN_VALUE -> { clipped++; Short.MIN_VALUE.toInt() }
                else -> scaled
            }
            buffer[i] = bounded.toShort()
        }
        return clipped
    }

    /** Root-mean-square of the first [count] samples, normalised to 0..1 of full scale. */
    fun rms(buffer: ShortArray, count: Int): Float {
        val n = count.coerceIn(0, buffer.size)
        if (n == 0) return 0f
        var sum = 0.0
        for (i in 0 until n) {
            val s = buffer[i].toDouble()
            sum += s * s
        }
        return (sqrt(sum / n) / FULL_SCALE).toFloat().coerceIn(0f, 1f)
    }

    /** Zero-fills the first [count] samples (used while voice output is muted). */
    fun fillSilence(buffer: ShortArray, count: Int) {
        buffer.fill(0, 0, count.coerceIn(0, buffer.size))
    }

    /** Rounds a byte count up to a whole number of frames, at least one frame. */
    fun alignToFrame(bytes: Int, bytesPerFrame: Int): Int {
        require(bytesPerFrame > 0)
        val frames = (bytes + bytesPerFrame - 1) / bytesPerFrame
        return frames.coerceAtLeast(1) * bytesPerFrame
    }
}
