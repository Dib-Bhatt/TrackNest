package com.tracknest.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PeaksFrameCountTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun peaksPerUsesFixedFrameBuckets() {
        assertArrayEquals(floatArrayOf(0.4f, 0.3f, 0.9f), peaksPer(floatArrayOf(0.1f, -0.4f, 0.2f, 0.3f, -0.9f), 2), 0f)
        assertEquals(0, peaksPer(FloatArray(0), 256).size)
    }

    @Test fun frameCountReadsHeaderOnly() {
        val f = tmp.newFile("a.wav")
        f.outputStream().use { WavIO.writeFloatMono(it, FloatArray(1234), 48000) }
        assertEquals(1234L, WavIO.frameCount(f))
        val g = tmp.newFile("b.wav")
        g.outputStream().use { WavIO.write16Stereo(it, FloatArray(77), 48000) }
        assertEquals(77L, WavIO.frameCount(g))
        assertEquals(0L, WavIO.frameCount(File(tmp.root, "missing.wav")))
    }
}
