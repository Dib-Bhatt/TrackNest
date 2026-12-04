package com.tracknest.app

import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Minimal WAV reader/writer. Pure Kotlin so it can be unit-tested on the JVM. */
object WavIO {
    /** Reads format 3 (32-bit float) or 1 (16-bit PCM), mono or stereo; stereo is averaged to mono. */
    fun readMono(file: File): Pair<FloatArray, Int> = parseMono(file.readBytes())

    fun parseMono(bytes: ByteArray): Pair<FloatArray, Int> {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(
            bytes.size >= 12 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(bytes, 8, 4, Charsets.US_ASCII) == "WAVE"
        ) { "Not a WAV file" }
        var pos = 12L
        var format = 0
        var channels = 0
        var rate = 0
        var bits = 0
        var haveFmt = false
        while (pos + 8 <= bytes.size) {
            val p = pos.toInt()
            val id = String(bytes, p, 4, Charsets.US_ASCII)
            val declared = bb.getInt(p + 4).toLong() and 0xFFFFFFFFL
            val body = p + 8
            val remaining = (bytes.size - body).toLong()
            if (id == "fmt " && declared >= 16 && remaining >= 16) {
                format = bb.getShort(body).toInt() and 0xFFFF
                channels = bb.getShort(body + 2).toInt() and 0xFFFF
                rate = bb.getInt(body + 4)
                bits = bb.getShort(body + 14).toInt() and 0xFFFF
                haveFmt = true
            } else if (id == "data") {
                require(haveFmt) { "data chunk before fmt chunk" }
                // An unfinalized/odd file may declare 0 or too much; trust the file length then.
                val len = if (declared == 0L || declared > remaining) remaining else declared
                return decode(bb, body, len.toInt(), format, channels, bits) to rate
            }
            pos = body + declared + (declared and 1L) // chunks are word-aligned
        }
        throw IllegalArgumentException("No data chunk")
    }

    private fun decode(bb: ByteBuffer, off: Int, len: Int, format: Int, channels: Int, bits: Int): FloatArray {
        require(channels in 1..2) { "Unsupported channel count $channels" }
        require((format == 3 && bits == 32) || (format == 1 && bits == 16)) { "Unsupported WAV format $format/$bits" }
        val bps = bits / 8
        val frames = len / (bps * channels)
        val out = FloatArray(frames)
        for (i in 0 until frames) {
            var sum = 0f
            for (c in 0 until channels) {
                val at = off + (i * channels + c) * bps
                sum += if (format == 3) bb.getFloat(at) else bb.getShort(at) / 32768f
            }
            out[i] = sum / channels
        }
        return out
    }

    /** Frame count from the WAV header alone (no sample decoding); 0 if the file is missing or unreadable. */
    fun frameCount(file: File): Long = try {
        java.io.RandomAccessFile(file, "r").use { f ->
            val head = ByteArray(12)
            f.readFully(head)
            require(String(head, 0, 4, Charsets.US_ASCII) == "RIFF" && String(head, 8, 4, Charsets.US_ASCII) == "WAVE")
            var blockAlign = 0
            var frames = 0L
            while (f.filePointer + 8 <= f.length()) {
                val h = ByteArray(8)
                f.readFully(h)
                val id = String(h, 0, 4, Charsets.US_ASCII)
                val size = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN).getInt(4).toLong() and 0xFFFFFFFFL
                if (id == "fmt ") {
                    val fmt = ByteArray(16)
                    f.readFully(fmt)
                    blockAlign = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN).getShort(12).toInt() and 0xFFFF
                    f.seek(f.filePointer + size - 16 + (size and 1))
                } else if (id == "data") {
                    val remaining = f.length() - f.filePointer
                    val len = if (size == 0L || size > remaining) remaining else size
                    frames = if (blockAlign > 0) len / blockAlign else 0L
                    break
                } else f.seek(f.filePointer + size + (size and 1))
            }
            frames
        }
    } catch (e: Exception) { 0L }

    /** 32-bit float mono WAV (format 3), the format imported audio is stored in. */
    fun writeFloatMono(out: OutputStream, samples: FloatArray, rate: Int) {
        val dataLen = samples.size * 4
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + dataLen).put("WAVE".toByteArray())
        h.put("fmt ".toByteArray()).putInt(16).putShort(3).putShort(1)
        h.putInt(rate).putInt(rate * 4).putShort(4).putShort(32)
        h.put("data".toByteArray()).putInt(dataLen)
        out.write(h.array())
        val chunk = ByteBuffer.allocate(4096 * 4).order(ByteOrder.LITTLE_ENDIAN)
        var i = 0
        while (i < samples.size) {
            chunk.clear()
            val end = minOf(samples.size, i + 4096)
            while (i < end) chunk.putFloat(samples[i++])
            out.write(chunk.array(), 0, chunk.position())
        }
        out.flush()
    }

    fun write16Mono(out: OutputStream, samples: FloatArray, rate: Int) = write16(out, samples, rate, 1)

    /** Takes a mono signal and writes it to both channels. */
    fun write16Stereo(out: OutputStream, samples: FloatArray, rate: Int) = write16(out, samples, rate, 2)

    private fun write16(out: OutputStream, s: FloatArray, rate: Int, ch: Int) {
        val dataLen = s.size * 2 * ch
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + dataLen).put("WAVE".toByteArray())
        h.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(ch.toShort())
        h.putInt(rate).putInt(rate * ch * 2).putShort((ch * 2).toShort()).putShort(16)
        h.put("data".toByteArray()).putInt(dataLen)
        out.write(h.array())
        val chunk = ByteBuffer.allocate(4096 * 2 * ch).order(ByteOrder.LITTLE_ENDIAN)
        var i = 0
        while (i < s.size) {
            chunk.clear()
            val end = minOf(s.size, i + 4096)
            while (i < end) {
                val v = (s[i].coerceIn(-1f, 1f) * 32768f).roundToInt().coerceIn(-32768, 32767).toShort()
                repeat(ch) { chunk.putShort(v) }
                i++
            }
            out.write(chunk.array(), 0, chunk.position())
        }
        out.flush()
    }
}
