package com.tracknest.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Encodes the 16-bit PCM WAV written by renderMix into an MP4 that phone galleries list as a video:
 * AAC-LC (256 kbps) audio plus an H.264 still-picture track (project title and mix waveform).
 * Everything runs on the phone with the platform codecs.
 */
object Mp4Export {
    private const val W = 720
    private const val H = 720

    private class Sample(val data: ByteArray, val pts: Long, val flags: Int)

    fun encode(wav: File, out: File, title: String) {
        val (rate, ch) = wav.inputStream().use { s ->
            val h = ByteArray(44)
            if (s.read(h) != 44) throw IllegalStateException("bad mix file")
            val bb = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
            bb.getInt(24) to bb.getShort(22).toInt()
        }
        val frames = (wav.length() - 44) / (2 * ch)
        val durUs = frames * 1_000_000L / rate
        val (aFmt, audio) = encodeAudio(wav, rate, ch)
        val (vFmt, video) = encodeVideo(cover(wav, ch, title), durUs)

        val mux = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            val at = mux.addTrack(aFmt)
            val vt = mux.addTrack(vFmt)
            mux.start()
            val info = MediaCodec.BufferInfo()
            var ai = 0
            var vi = 0
            while (ai < audio.size || vi < video.size) { // interleave by time
                val useVideo = ai >= audio.size || (vi < video.size && video[vi].pts <= audio[ai].pts)
                val s = if (useVideo) video[vi++] else audio[ai++]
                info.set(0, s.data.size, s.pts, s.flags)
                mux.writeSampleData(if (useVideo) vt else at, ByteBuffer.wrap(s.data), info)
            }
            mux.stop()
        } finally {
            mux.release()
        }
    }

    private fun encodeAudio(wav: File, rate: Int, ch: Int): Pair<MediaFormat, List<Sample>> {
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, ch).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 256_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val out = ArrayList<Sample>()
        var outFmt: MediaFormat? = null
        try {
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val bpf = 2 * ch
            val tmp = ByteArray(16384)
            var inputDone = false
            var framesIn = 0L
            wav.inputStream().buffered().use { ins ->
                ins.skip(44)
                while (true) {
                    if (!inputDone) {
                        val i = codec.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val buf = codec.getInputBuffer(i)!!
                            buf.clear()
                            val want = minOf(tmp.size, buf.remaining()) / bpf * bpf
                            var n = readFully(ins, tmp, want)
                            n -= n % bpf
                            val pts = framesIn * 1_000_000L / rate
                            if (n <= 0) {
                                codec.queueInputBuffer(i, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                buf.put(tmp, 0, n)
                                codec.queueInputBuffer(i, 0, n, pts, 0)
                                framesIn += n / bpf
                            }
                        }
                    }
                    val r = drain(codec, out)
                    if (r.first != null) outFmt = r.first
                    if (r.second) break
                }
            }
        } finally {
            try { codec.stop() } catch (_: Exception) {}
            codec.release()
        }
        return (outFmt ?: throw IllegalStateException("audio encoder gave no format")) to out
    }

    /** One still frame per second until the end of the audio; the encoder turns repeats into tiny frames. */
    private fun encodeVideo(img: Bitmap, durUs: Long): Pair<MediaFormat, List<Sample>> {
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, W, H).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 1_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }
        val (y, u, v) = toYuv(img)
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val out = ArrayList<Sample>()
        var outFmt: MediaFormat? = null
        try {
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val last = durUs.coerceAtLeast(0L)
            var pts = 0L
            var inputDone = false
            while (true) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        if (pts > last) {
                            codec.queueInputBuffer(i, 0, 0, last, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val image = codec.getInputImage(i) ?: throw IllegalStateException("video encoder has no image input")
                            putPlane(image.planes[0], y, W, H)
                            putPlane(image.planes[1], u, W / 2, H / 2)
                            putPlane(image.planes[2], v, W / 2, H / 2)
                            codec.queueInputBuffer(i, 0, W * H * 3 / 2, pts, 0)
                            pts = if (pts == last) last + 1 else minOf(pts + 1_000_000L, last)
                        }
                    }
                }
                val r = drain(codec, out)
                if (r.first != null) outFmt = r.first
                if (r.second) break
            }
        } finally {
            try { codec.stop() } catch (_: Exception) {}
            codec.release()
        }
        return (outFmt ?: throw IllegalStateException("video encoder gave no format")) to out
    }

    /** Collects ready output; returns (new format or null, reached end of stream). */
    private fun drain(codec: MediaCodec, out: MutableList<Sample>): Pair<MediaFormat?, Boolean> {
        val info = MediaCodec.BufferInfo()
        var fmt: MediaFormat? = null
        while (true) {
            val o = codec.dequeueOutputBuffer(info, 10_000)
            when {
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> fmt = codec.outputFormat
                o >= 0 -> {
                    val ob = codec.getOutputBuffer(o)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                        val b = ByteArray(info.size)
                        ob.position(info.offset)
                        ob.get(b)
                        out += Sample(b, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return fmt to true
                }
                else -> return fmt to false
            }
        }
    }

    private fun putPlane(p: android.media.Image.Plane, src: ByteArray, w: Int, h: Int) {
        val buf = p.buffer
        val rs = p.rowStride
        val ps = p.pixelStride
        for (row in 0 until h) {
            val base = row * rs
            if (ps == 1) {
                buf.position(base)
                buf.put(src, row * w, w)
            } else {
                for (x in 0 until w) buf.put(base + x * ps, src[row * w + x])
            }
        }
    }

    private fun toYuv(b: Bitmap): Triple<ByteArray, ByteArray, ByteArray> {
        val px = IntArray(W * H)
        b.getPixels(px, 0, W, 0, 0, W, H)
        val y = ByteArray(W * H)
        val u = ByteArray(W * H / 4)
        val v = ByteArray(W * H / 4)
        for (i in px.indices) {
            val c = px[i]
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val bl = c and 255
            y[i] = (((66 * r + 129 * g + 25 * bl + 128) shr 8) + 16).toByte()
        }
        for (row in 0 until H / 2) for (x in 0 until W / 2) {
            val c = px[(row * 2) * W + x * 2]
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val bl = c and 255
            u[row * (W / 2) + x] = (((-38 * r - 74 * g + 112 * bl + 128) shr 8) + 128).toByte()
            v[row * (W / 2) + x] = (((112 * r - 94 * g - 18 * bl + 128) shr 8) + 128).toByte()
        }
        return Triple(y, u, v)
    }

    /** Cover art: dark gradient, the mix waveform, the project title. Original design. */
    private fun cover(wav: File, ch: Int, title: String): Bitmap {
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        cv.drawRect(0f, 0f, W.toFloat(), H.toFloat(), Paint().apply {
            shader = LinearGradient(0f, 0f, W.toFloat(), H.toFloat(), 0xFF1A1030.toInt(), 0xFF0B2A33.toInt(), Shader.TileMode.CLAMP)
        })
        // Waveform: peak per column of the mixed file.
        val cols = 160
        val peaks = FloatArray(cols)
        val frames = ((wav.length() - 44) / (2 * ch)).coerceAtLeast(1)
        val per = (frames / cols).coerceAtLeast(1)
        wav.inputStream().buffered().use { ins ->
            ins.skip(44)
            val fr = ByteArray(2 * ch)
            for (c in 0 until cols) {
                var pk = 0
                for (k in 0 until per) {
                    if (readFully(ins, fr, fr.size) < fr.size) break
                    val s = kotlin.math.abs(((fr[1].toInt() shl 8) or (fr[0].toInt() and 255)).toShort().toInt())
                    if (s > pk) pk = s
                }
                peaks[c] = pk / 32768f
            }
        }
        val wp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3FD0C9.toInt(); strokeWidth = 2.5f; strokeCap = Paint.Cap.ROUND }
        val mid = H * 0.58f
        val step = (W - 80f) / cols
        for (c in 0 until cols) {
            val a = (peaks[c] * 140f).coerceAtLeast(2f)
            val x = 40f + c * step
            cv.drawLine(x, mid - a, x, mid + a, wp)
        }
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = 52f; isFakeBoldText = true }
        var t = title.ifBlank { "Untitled" }
        while (tp.measureText(t) > W - 80 && tp.textSize > 30f) tp.textSize -= 2f
        if (tp.measureText(t) > W - 80) {
            while (tp.measureText("$t…") > W - 80 && t.length > 1) t = t.dropLast(1)
            t += "…"
        }
        cv.drawText(t, 40f, 130f, tp)
        tp.apply { textSize = 28f; isFakeBoldText = false; color = 0xFFB8B4C8.toInt() }
        cv.drawText("Made with TrackNest", 40f, H - 50f, tp)
        return bmp
    }

    /** Reads up to [len] bytes, looping over short reads; returns the count (0 at end of file). */
    private fun readFully(ins: java.io.InputStream, b: ByteArray, len: Int): Int {
        var got = 0
        while (got < len) {
            val r = ins.read(b, got, len - got)
            if (r < 0) break
            got += r
        }
        return got
    }
}
