package com.tracknest.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipOpsTest {
    private val rate = 48000
    private val min = ClipOps.minLen(rate)
    private fun clip(id: String = "a", start: Long = 1000, off: Long = 500, len: Long = 2000) = Clip(id, "f.wav", start, off, len)

    @Test fun minLenIs10Ms() = assertEquals(480L, min)

    @Test fun snapRoundsToNearestGrid() {
        val grid = ClipOps.gridFrames(rate, 120) // 24000 frames per beat
        assertEquals(24000L, grid)
        assertEquals(24000L, ClipOps.snap(13000, grid))
        assertEquals(0L, ClipOps.snap(11000, grid))
        assertEquals(13000L, ClipOps.snap(13000, 0)) // snap off
    }

    @Test fun moveSnapsAndClampsAtZero() {
        val c = clip()
        assertEquals(24000L, ClipOps.move(c, 25000, 24000).start)
        assertEquals(0L, ClipOps.move(c, -500).start)
        assertEquals(777L, ClipOps.move(c, 777).start)
        assertEquals(c.length, ClipOps.move(c, 5000).length)
    }

    @Test fun trimStartKeepsAudioInPlace() {
        val c = clip(start = 1000, off = 500, len = 2000) // end 3000
        val t = ClipOps.trimStart(c, 1400, min)
        assertEquals(1400L, t.start)
        assertEquals(900L, t.srcOffset)
        assertEquals(1600L, t.length)
        assertEquals(c.end, t.end)
    }

    @Test fun trimStartCannotPassFileBeginningOrMinLength() {
        val c = clip(start = 1000, off = 500, len = 2000)
        val left = ClipOps.trimStart(c, -9999, min)
        assertEquals(500L, left.start) // only 500 frames of file exist before the clip
        assertEquals(0L, left.srcOffset)
        val right = ClipOps.trimStart(c, 99999, min)
        assertEquals(c.end - min, right.start)
        assertEquals(min, right.length)
        val atZero = ClipOps.trimStart(clip(start = 100, off = 5000, len = 2000), -50, min)
        assertEquals(0L, atZero.start) // never before time 0
    }

    @Test fun trimEndRespectsFileBoundsAndMinLength() {
        val c = clip(start = 1000, off = 500, len = 2000)
        assertEquals(1500L, ClipOps.trimEnd(c, 2500, 10000, min).length)
        assertEquals(min, ClipOps.trimEnd(c, 0, 10000, min).length)
        assertEquals(2500L, ClipOps.trimEnd(c, 99999, 3000, min).length) // file has 3000 frames, 500 skipped
        assertEquals(1000L, ClipOps.trimEnd(c, 2000, 10000, min).start)
    }

    @Test fun trimSnapsEdge() {
        val c = clip(start = 24000, off = 0, len = 48000)
        assertEquals(48000L, ClipOps.trimEnd(c, 47000, 100000, min, 24000).end) // 47000 snaps to 48000
        assertEquals(24000L, ClipOps.trimStart(c, 20000, min, 24000).start)
    }

    @Test fun splitMath() {
        val c = clip(start = 1000, off = 500, len = 2000).copy(fadeIn = true, fadeOut = true)
        val (l, r) = ClipOps.split(c, 1800, min, "b")!!
        assertEquals(1000L, l.start); assertEquals(800L, l.length); assertEquals(500L, l.srcOffset)
        assertEquals("a", l.id); assertEquals("b", r.id)
        assertEquals(1800L, r.start); assertEquals(1200L, r.length); assertEquals(1300L, r.srcOffset)
        assertEquals(c.end, r.end)
        assertTrue(l.fadeIn && !l.fadeOut && !r.fadeIn && r.fadeOut)
    }

    @Test fun splitRejectsOutsideAndTooCloseToEdges() {
        val c = clip(start = 1000, off = 0, len = 2000)
        assertNull(ClipOps.split(c, 1000, min))
        assertNull(ClipOps.split(c, 3000, min))
        assertNull(ClipOps.split(c, 500, min))
        assertNull(ClipOps.split(c, 1100, min)) // left half shorter than 10 ms
        assertEquals(1000L + min, ClipOps.split(c, 1000 + min, min)!!.second.start)
    }

    @Test fun duplicateAndRepeatPositions() {
        val c = clip(start = 1000, off = 500, len = 2000)
        val d = ClipOps.duplicate(c, "d")
        assertEquals(3000L, d.start); assertEquals(500L, d.srcOffset); assertEquals(2000L, d.length); assertEquals("d", d.id)
        var n = 0
        val r = ClipOps.repeat(c, 3) { "r${n++}" }
        assertEquals(listOf(3000L, 5000L, 7000L), r.map { it.start })
        assertEquals(listOf("r0", "r1", "r2"), r.map { it.id })
        assertTrue(r.all { it.length == 2000L && it.srcOffset == 500L })
        assertEquals(0, ClipOps.repeat(c, 0).size)
    }

    @Test fun deleteRemovesOnlyThatClip() {
        val list = listOf(clip("a"), clip("b", start = 5000))
        assertEquals(listOf("b"), ClipOps.delete(list, "a").map { it.id })
        assertEquals(2, ClipOps.delete(list, "zzz").size)
    }

    @Test fun toggleFadesTurnsBothOnThenOff() {
        val on = ClipOps.toggleFades(clip())
        assertTrue(on.fadeIn && on.fadeOut)
        val off = ClipOps.toggleFades(on)
        assertTrue(!off.fadeIn && !off.fadeOut)
        assertTrue(ClipOps.toggleFades(clip().copy(fadeIn = true)).fadeOut)
    }

    @Test fun crossTrackMove() {
        val t0 = Track("t0", "A", listOf(clip("a", 0), clip("b", 9000)))
        val t1 = Track("t1", "B", listOf(clip("c", 4000)))
        val moved = ClipOps.place(listOf(t0, t1), clip("a", start = 6000), 1)
        assertEquals(listOf("b"), moved[0].clips.map { it.id })
        assertEquals(listOf("c", "a"), moved[1].clips.map { it.id })
        assertEquals(6000L, moved[1].clips[1].start)
        // same-track move just repositions and keeps order sorted
        val same = ClipOps.place(listOf(t0, t1), clip("a", start = 20000), 0)
        assertEquals(listOf("b", "a"), same[0].clips.map { it.id })
        assertEquals(1, same[1].clips.size)
        assertEquals(listOf(t0, t1), ClipOps.place(listOf(t0, t1), clip("a"), 5)) // bad target: unchanged
        assertEquals(0 to clip("a", 0), ClipOps.find(listOf(t0, t1), "a"))
        assertNull(ClipOps.find(listOf(t0, t1), "x"))
    }

    @Test fun overwriteCutsWhatItCovers() {
        val old = listOf(
            Clip("a", "f", 0, 0, 1000),      // 0..1000 partly covered on its right
            Clip("b", "f", 1200, 0, 300),    // 1200..1500 fully covered
            Clip("c", "f", 1800, 100, 1000), // 1800..2800 partly covered on its left
            Clip("d", "f", 5000, 0, 100),    // untouched
        )
        var n = 0
        val out = ClipOps.overwrite(old, Clip("new", "g", 800, 0, 1400)) { "x${n++}" } // 800..2200
        assertEquals(listOf("a", "new", "c", "d"), out.map { it.id })
        assertEquals(800L, out[0].length)
        assertEquals(2200L, out[2].start); assertEquals(600L, out[2].length); assertEquals(500L, out[2].srcOffset)
    }

    @Test fun overwriteSplitsAContainingClip() {
        var n = 0
        val out = ClipOps.overwrite(listOf(Clip("a", "f", 0, 0, 3000)), Clip("new", "g", 1000, 0, 500)) { "x${n++}" }
        assertEquals(listOf("a", "new", "x0"), out.map { it.id })
        assertEquals(1000L, out[0].length)
        assertEquals(1500L, out[2].start); assertEquals(1500L, out[2].length); assertEquals(1500L, out[2].srcOffset)
    }

    @Test fun lengthOfIsLatestClipEnd() {
        val tr = listOf(Track("a", "A", listOf(clip("a", 0, 0, 100))), Track("b", "B", listOf(clip("b", 500, 0, 700))))
        assertEquals(1200L, ClipOps.lengthOf(tr))
        assertEquals(0L, ClipOps.lengthOf(emptyList()))
    }

    @Test fun fadeFramesIsQuarterOfShortClipsCappedAt250Ms() {
        assertEquals(12000, ClipOps.fadeFrames(clip(len = 100000), true, rate))
        assertEquals(250, ClipOps.fadeFrames(clip(len = 1000), true, rate))
        assertEquals(0, ClipOps.fadeFrames(clip(len = 1000), false, rate))
    }
}
