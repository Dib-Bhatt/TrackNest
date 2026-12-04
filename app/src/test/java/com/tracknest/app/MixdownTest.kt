package com.tracknest.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

// Mixing moved into the native engine (renderMix), so only the waveform envelope helper remains here.
class MixdownTest {
    @Test fun peaksTakeBucketMaximum() {
        assertArrayEquals(floatArrayOf(0.5f, 0.9f), peaks(floatArrayOf(0.1f, -0.5f, 0.2f, -0.9f), 2), 0f)
    }

    @Test fun peaksOfEmptyInputAreZero() {
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), peaks(FloatArray(0), 3), 0f)
    }

    @Test fun moreBucketsThanSamplesStillCoversEverySample() {
        val out = peaks(floatArrayOf(0.25f, -0.75f), 8)
        assertEquals(8, out.size)
        assertEquals(0.75f, out.max(), 0f)
        assertEquals(0.25f, out.filter { it > 0f }.min(), 0f)
    }
}
