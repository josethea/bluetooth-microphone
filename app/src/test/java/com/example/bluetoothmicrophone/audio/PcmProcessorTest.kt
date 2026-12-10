package com.example.bluetoothmicrophone.audio

import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PcmProcessorTest {

    @Test
    fun unityGainLeavesSamplesUnchanged() {
        val buf = shortArrayOf(0, 1000, -1000, Short.MAX_VALUE, Short.MIN_VALUE)
        val clipped = PcmProcessor.applyGain(buf, buf.size, 1f)
        assertEquals(0, clipped)
        assertArrayEquals(shortArrayOf(0, 1000, -1000, Short.MAX_VALUE, Short.MIN_VALUE), buf)
    }

    @Test
    fun halfGainScalesSamples() {
        val buf = shortArrayOf(1000, -1000, 3)
        PcmProcessor.applyGain(buf, buf.size, 0.5f)
        assertArrayEquals(shortArrayOf(500, -500, 2), buf)
    }

    @Test
    fun maxGainSaturatesInsteadOfWrapping() {
        val buf = shortArrayOf(30000, -30000, 10000)
        val clipped = PcmProcessor.applyGain(buf, buf.size, 1.5f)
        assertEquals(2, clipped)
        assertArrayEquals(shortArrayOf(Short.MAX_VALUE, Short.MIN_VALUE, 15000), buf)
    }

    @Test
    fun zeroGainSilences() {
        val buf = shortArrayOf(1234, -4321)
        PcmProcessor.applyGain(buf, buf.size, 0f)
        assertArrayEquals(shortArrayOf(0, 0), buf)
    }

    @Test
    fun gainOnlyTouchesRequestedSamples() {
        val buf = shortArrayOf(100, 100, 100)
        PcmProcessor.applyGain(buf, 2, 0.5f)
        assertArrayEquals(shortArrayOf(50, 50, 100), buf)
        PcmProcessor.applyGain(buf, 99, 1.5f) // count beyond size is bounded
        assertArrayEquals(shortArrayOf(75, 75, 150), buf)
    }

    @Test
    fun gainIsClampedToSupportedRange() {
        assertEquals(1.5f, PcmProcessor.clampGain(3f))
        assertEquals(0f, PcmProcessor.clampGain(-2f))
        assertEquals(1f, PcmProcessor.clampGain(Float.NaN))
        assertEquals(0.75f, PcmProcessor.clampGain(0.75f))
        val buf = shortArrayOf(10000)
        PcmProcessor.applyGain(buf, 1, 10f) // treated as 1.5
        assertEquals(15000.toShort(), buf[0])
    }

    @Test
    fun rmsOfSilenceIsZero() {
        assertEquals(0f, PcmProcessor.rms(ShortArray(480), 480), 0f)
        assertEquals(0f, PcmProcessor.rms(ShortArray(4), 0), 0f)
    }

    @Test
    fun rmsOfFullScaleSquareWaveIsOne() {
        val buf = ShortArray(100) { if (it % 2 == 0) Short.MIN_VALUE else Short.MIN_VALUE }
        assertEquals(1f, PcmProcessor.rms(buf, buf.size), 1e-4f)
    }

    @Test
    fun rmsOfSineIsAmplitudeOverRootTwo() {
        val amplitude = 16384.0
        val buf = ShortArray(4800) { (amplitude * sin(2 * PI * 1000 * it / 48000.0)).roundToInt().toShort() }
        val expected = (amplitude / 32768.0 / kotlin.math.sqrt(2.0)).toFloat()
        assertEquals(expected, PcmProcessor.rms(buf, buf.size), 1e-3f)
    }

    @Test
    fun fillSilenceZeroesPrefixOnly() {
        val buf = shortArrayOf(5, 5, 5)
        PcmProcessor.fillSilence(buf, 2)
        assertArrayEquals(shortArrayOf(0, 0, 5), buf)
    }

    @Test
    fun alignToFrameRoundsUp() {
        assertEquals(3842, PcmProcessor.alignToFrame(3841, 2))
        assertEquals(3840, PcmProcessor.alignToFrame(3840, 2))
        assertEquals(2, PcmProcessor.alignToFrame(0, 2))
    }
}
