package com.tracknest.app

import kotlin.math.abs

/** Max-abs envelope in [n] buckets, for the waveform display. (Mixing now happens in the engine via renderMix.) */
fun peaks(samples: FloatArray, n: Int): FloatArray {
    val out = FloatArray(n)
    if (samples.isEmpty()) return out
    for (b in 0 until n) {
        val from = (b.toLong() * samples.size / n).toInt()
        val to = ((b + 1L) * samples.size / n).toInt().coerceAtLeast(from + 1).coerceAtMost(samples.size)
        var m = 0f
        for (i in from until to) m = maxOf(m, abs(samples[i]))
        out[b] = m
    }
    return out
}

/** Max-abs per [per] frames (the last bucket may be shorter): the base-resolution waveform cache. */
fun peaksPer(samples: FloatArray, per: Int): FloatArray {
    val out = FloatArray((samples.size + per - 1) / per)
    for (b in out.indices) {
        var m = 0f
        val end = minOf(samples.size, (b + 1) * per)
        for (i in b * per until end) m = maxOf(m, abs(samples[i]))
        out[b] = m
    }
    return out
}
