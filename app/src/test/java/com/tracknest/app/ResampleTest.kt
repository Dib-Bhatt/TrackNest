package com.tracknest.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class ResampleTest {
    private fun sine(hz: Double, rate: Int, seconds: Double) =
        FloatArray((rate * seconds).toInt()) { sin(2 * PI * hz * it / rate).toFloat() }

    /** Rising zero crossings per second. */
    private fun frequency(s: FloatArray, rate: Int): Double {
        var n = 0
        for (i in 1 until s.size) if (s[i - 1] < 0f && s[i] >= 0f) n++
        return n * rate.toDouble() / s.size
    }

    @Test fun lengthScalesWithRate() {
        assertEquals(48000, resampleLinear(FloatArray(44100), 44100, 48000).size)
        assertEquals(22050, resampleLinear(FloatArray(44100), 44100, 22050).size)
    }

    @Test fun sameRateReturnsInput() {
        val a = floatArrayOf(0.1f, 0.2f)
        assertArrayEquals(a, resampleLinear(a, 48000, 48000), 0f)
    }

    @Test fun sineFrequencyIsPreserved() {
        val src = sine(440.0, 44100, 1.0)
        val up = resampleLinear(src, 44100, 48000)
        val down = resampleLinear(src, 44100, 16000)
        assertTrue(abs(frequency(up, 48000) - 440.0) < 3.0)
        assertTrue(abs(frequency(down, 16000) - 440.0) < 3.0)
    }

    @Test fun interpolatesBetweenSamples() {
        val out = resampleLinear(floatArrayOf(0f, 1f), 1, 2)
        assertEquals(0f, out[0], 1e-6f)
        assertEquals(0.5f, out[1], 1e-6f)
    }

    @Test fun floatWavRoundTrips() {
        val s = floatArrayOf(0f, 0.5f, -0.25f, 1f)
        val b = ByteArrayOutputStream().also { WavIO.writeFloatMono(it, s, 48000) }.toByteArray()
        val (back, rate) = WavIO.parseMono(b)
        assertEquals(48000, rate)
        assertArrayEquals(s, back, 0f)
    }

    @Test fun noteNameAndCents() {
        val a4 = noteFor(440f)
        assertEquals("A", a4.name); assertEquals(4, a4.octave); assertEquals(0f, a4.cents, 0.01f)
        val e2 = noteFor(82.41f)
        assertEquals("E", e2.name); assertEquals(2, e2.octave); assertTrue(abs(e2.cents) < 1f)
        val sharp = noteFor(440f * 1.0145f) // about +25 cents
        assertEquals("A", sharp.name); assertTrue(sharp.cents in 20f..30f)
    }
}
