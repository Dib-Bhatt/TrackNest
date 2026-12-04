package com.tracknest.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavIOTest {
    private fun wav(format: Int, channels: Int, rate: Int, bits: Int, data: ByteArray, extraChunk: ByteArray? = null): ByteArray {
        val b = ByteBuffer.allocate(44 + data.size + (extraChunk?.size ?: 0)).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(b.capacity() - 8).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(format.toShort()).putShort(channels.toShort())
        b.putInt(rate).putInt(rate * channels * bits / 8).putShort((channels * bits / 8).toShort()).putShort(bits.toShort())
        if (extraChunk != null) b.put(extraChunk)
        b.put("data".toByteArray()).putInt(data.size).put(data)
        return b.array()
    }

    @Test fun mono16RoundTrip() {
        val src = floatArrayOf(0f, 0.5f, -0.5f, 0.999f, -1f, 0.1234f)
        val out = ByteArrayOutputStream()
        WavIO.write16Mono(out, src, 44100)
        val (back, rate) = WavIO.parseMono(out.toByteArray())
        assertEquals(44100, rate)
        assertEquals(src.size, back.size)
        for (i in src.indices) assertEquals(src[i].toDouble(), back[i].toDouble(), 1.0 / 32768)
    }

    @Test fun engineStyleFloatWavReadsExactly() {
        val src = floatArrayOf(0.25f, -0.75f, 0.123456f, 1f)
        val data = ByteBuffer.allocate(src.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        src.forEach { data.putFloat(it) }
        val bytes = wav(3, 1, 48000, 32, data.array())
        assertEquals(44, bytes.size - src.size * 4)
        val (back, rate) = WavIO.parseMono(bytes)
        assertEquals(48000, rate)
        assertArrayEquals(src, back, 0f)
    }

    @Test fun stereo16DownmixesToMono() {
        val data = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        data.putShort(16384).putShort(-16384) // -> 0
        data.putShort(16384).putShort(8192)   // -> 0.375
        val (back, _) = WavIO.parseMono(wav(1, 2, 48000, 16, data.array()))
        assertArrayEquals(floatArrayOf(0f, 0.375f), back, 0f)
    }

    @Test fun skipsUnknownChunksBeforeData() {
        // odd-sized chunk: must be skipped together with its pad byte
        val list = ByteBuffer.allocate(8 + 3 + 1).order(ByteOrder.LITTLE_ENDIAN)
        list.put("LIST".toByteArray()).putInt(3).put(byteArrayOf(1, 2, 3, 0))
        val data = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(16384)
        val (back, _) = WavIO.parseMono(wav(1, 1, 8000, 16, data.array(), list.array()))
        assertArrayEquals(floatArrayOf(0.5f), back, 0f)
    }
}
