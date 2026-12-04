package com.tracknest.app

import kotlin.math.floor

/**
 * Linear-interpolation resampler for imported audio.
 * shortcut: no low-pass before downsampling, so content above the new Nyquist aliases; swap in a windowed-sinc if that is audible.
 */
fun resampleLinear(src: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
    require(srcRate > 0 && dstRate > 0) { "Bad sample rate" }
    if (srcRate == dstRate || src.isEmpty()) return src
    val n = (src.size.toLong() * dstRate / srcRate).toInt().coerceAtLeast(1)
    val out = FloatArray(n)
    val step = srcRate.toDouble() / dstRate
    for (i in 0 until n) {
        val pos = i * step
        val i0 = floor(pos).toInt().coerceAtMost(src.size - 1)
        val i1 = (i0 + 1).coerceAtMost(src.size - 1)
        val f = (pos - i0).toFloat()
        out[i] = src[i0] * (1f - f) + src[i1] * f
    }
    return out
}
