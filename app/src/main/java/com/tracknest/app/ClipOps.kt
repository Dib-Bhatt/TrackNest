package com.tracknest.app

import java.util.UUID
import kotlin.math.max


const val MAX_CLIPS_PER_TRACK = 64 // the engine's per-track clip table size

/** Pure clip-editing math; every function returns new immutable values. Frames are engine sample frames. */
object ClipOps {
    /** Shortest clip a trim or split may leave: 10 ms. */
    fun minLen(rate: Int): Long = max(1L, rate * 10L / 1000)

    /** Engine fade length for a toggled fade: min(250 ms, clip length / 4). Un-toggled edges use 0 (engine default 3 ms). */
    fun fadeFrames(c: Clip, on: Boolean, rate: Int): Int =
        if (on) minOf(rate * 250L / 1000, c.length / 4).toInt().coerceAtLeast(0) else 0

    fun gridFrames(rate: Int, bpm: Int): Long = rate * 60L / bpm.coerceAtLeast(1)

    /** Nearest multiple of [grid]; [grid] <= 0 means snapping is off. */
    fun snap(frame: Long, grid: Long): Long =
        if (grid <= 0) frame else Math.round(frame.toDouble() / grid) * grid

    fun move(c: Clip, newStart: Long, grid: Long = 0): Clip = c.copy(start = snap(newStart, grid).coerceAtLeast(0))

    /** Drags the left edge: the source offset follows so the audio stays put on the timeline. */
    fun trimStart(c: Clip, newStart: Long, minLen: Long, grid: Long = 0): Clip {
        val lo = max(0L, c.start - c.srcOffset) // cannot reveal audio before the file begins or before time 0
        val hi = max(lo, c.end - minLen)
        val s = snap(newStart, grid).coerceIn(lo, hi)
        val d = s - c.start
        return c.copy(start = s, srcOffset = c.srcOffset + d, length = c.length - d)
    }

    /** Drags the right edge; [fileLen] is the source file's frame count. */
    fun trimEnd(c: Clip, newEnd: Long, fileLen: Long, minLen: Long, grid: Long = 0): Clip {
        val lo = c.start + minLen
        val hi = max(lo, c.start + (fileLen - c.srcOffset))
        val e = snap(newEnd, grid).coerceIn(lo, hi)
        return c.copy(length = e - c.start)
    }

    /** Splits at [at] (timeline frame); null unless both halves are at least [minLen] long. */
    fun split(c: Clip, at: Long, minLen: Long, newId: String = newId()): Pair<Clip, Clip>? {
        if (at - c.start < minLen || c.end - at < minLen) return null
        val d = at - c.start
        return c.copy(length = d, fadeOut = false) to
            c.copy(id = newId, start = at, srcOffset = c.srcOffset + d, length = c.length - d, fadeIn = false)
    }

    /** Copy placed directly after the original. */
    fun duplicate(c: Clip, newId: String = newId()): Clip = c.copy(id = newId, start = c.end)

    /** [n] copies laid back to back after the original. */
    fun repeat(c: Clip, n: Int, nextId: () -> String = ::newId): List<Clip> =
        List(n.coerceAtLeast(0)) { i -> c.copy(id = nextId(), start = c.end + i * c.length) }

    fun toggleFades(c: Clip): Clip {
        val on = !(c.fadeIn && c.fadeOut)
        return c.copy(fadeIn = on, fadeOut = on)
    }

    fun delete(clips: List<Clip>, id: String): List<Clip> = clips.filter { it.id != id }

    /**
     * Puts [nc] on a track, cutting whatever it overlaps: covered clips vanish, partly covered ones are trimmed,
     * a clip that fully contains [nc] is split around it. Used for new takes.
     */
    fun overwrite(clips: List<Clip>, nc: Clip, nextId: () -> String = ::newId): List<Clip> {
        val out = ArrayList<Clip>()
        for (c in clips) {
            if (c.end <= nc.start || c.start >= nc.end) { out += c; continue }
            if (c.start < nc.start) out += c.copy(length = nc.start - c.start, fadeOut = false)
            if (c.end > nc.end) {
                val d = nc.end - c.start
                out += c.copy(id = if (c.start < nc.start) nextId() else c.id, start = nc.end, srcOffset = c.srcOffset + d, length = c.end - nc.end, fadeIn = false)
            }
        }
        out += nc
        return out.sortedBy { it.start }
    }

    fun find(tracks: List<Track>, clipId: String): Pair<Int, Clip>? {
        for ((i, t) in tracks.withIndex()) t.clips.firstOrNull { it.id == clipId }?.let { return i to it }
        return null
    }

    /** Replaces the clip with [clip]'s id by [clip], moving it to track [toTrack] (cross-track move). */
    fun place(tracks: List<Track>, clip: Clip, toTrack: Int): List<Track> {
        if (toTrack !in tracks.indices) return tracks
        return tracks.mapIndexed { i, t ->
            val rest = t.clips.filter { it.id != clip.id }
            when {
                i == toTrack -> t.copy(clips = (rest + clip).sortedBy { it.start })
                rest.size != t.clips.size -> t.copy(clips = rest)
                else -> t
            }
        }
    }

    fun update(tracks: List<Track>, clipId: String, f: (Clip) -> Clip): List<Track> =
        tracks.map { t -> if (t.clips.any { it.id == clipId }) t.copy(clips = t.clips.map { if (it.id == clipId) f(it) else it }) else t }

    fun lengthOf(tracks: List<Track>): Long {
        var end = 0L
        for (t in tracks) for (c in t.clips) end = max(end, c.end)
        return end
    }


    private fun newId() = UUID.randomUUID().toString()
}
