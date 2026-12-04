package com.tracknest.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Gradient
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

private val RulerH = 48.dp
private val AddRowH = 56.dp
/** Empty strip above and below the clips in every lane: touches there always scroll, never grab a clip. */
private val ClipInset = 16.dp
private const val MIN_DP_PER_SEC = 8f
private const val MAX_DP_PER_SEC = 360f

/** A clip being dragged (move or trim); drawn instead of the stored clip and committed on release. */
data class ClipPreview(val clipId: String, val track: Int, val start: Long, val srcOffset: Long, val length: Long)

/** Timeline view state. Everything here is read in draw/layout lambdas so scrolling never recomposes the screen. */
@Stable
class TimelineState {
    var dpPerSec by mutableFloatStateOf(48f)
    var scrollX by mutableFloatStateOf(0f)
    var viewW by mutableIntStateOf(0)
    var viewH by mutableIntStateOf(0)
    var follow by mutableStateOf(true)
    var preview by mutableStateOf<ClipPreview?>(null)
    var loopPreview by mutableStateOf<LongArray?>(null)
}

private enum class Drag { NONE, PAN, MOVE, TRIM_L, TRIM_R, PINCH, SCRUB }

/** Ruler + lanes. Lanes are drawn straight into a viewport-sized canvas at the current scroll (no giant layouts). */
@Composable
fun StudioTimeline(vm: StudioViewModel, ts: TimelineState, p: Project, a: TrackActions, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val rate = vm.engineRate.coerceAtLeast(1)
    val rateS by rememberUpdatedState(rate)
    val pS by rememberUpdatedState(p)
    val dens = density.density
    fun ppf(): Double = ts.dpPerSec * dens.toDouble() / rateS
    val vScroll = rememberScrollState()
    val laneHpx = with(density) { LaneH.toPx() }
    val addRowPx = with(density) { AddRowH.toPx() }
    val rulerHpx = with(density) { RulerH.toPx() }

    fun maxScroll(): Float {
        val end = max(vm.lengthOf(pS), vm.positionFrames) * ppf()
        return max(0f, end.toFloat()) // a full screen of empty space after the last clip
    }

    fun zoomAbout(factor: Float, cx: Float) {
        val old = ppf()
        val focal = (cx + ts.scrollX) / old
        ts.dpPerSec = (ts.dpPerSec * factor).coerceIn(MIN_DP_PER_SEC, MAX_DP_PER_SEC)
        ts.scrollX = (focal * ppf() - cx).toFloat().coerceIn(0f, max(maxScroll(), (focal * ppf() - cx).toFloat()))
    }

    // Keep the playhead centred while playing; while paused, bring it back into view after a jump.
    LaunchedEffect(Unit) {
        snapshotFlow { vm.positionFrames to vm.playing }.collect { (pos, playing) ->
            // Never move the view under a dragging finger: the drag maps screen x -> frame, so
            // re-centring mid-drag makes the playhead run away (bug: ruler drag jumped to 0:00).
            if (ts.viewW <= 0 || vm.scrubbing) return@collect
            val x = (pos * ppf()).toFloat()
            if (playing) {
                if (ts.follow) ts.scrollX = max(0f, x - ts.viewW / 2f)
            } else if (x < ts.scrollX || x > ts.scrollX + ts.viewW) {
                ts.scrollX = max(0f, x - ts.viewW / 2f)
            }
        }
    }
    LaunchedEffect(vm.playing) { if (vm.playing) ts.follow = true }

    Row(modifier) {
        val headerW = 164.dp
        Column(Modifier.width(headerW).fillMaxHeight()) {
            Row(
                Modifier.fillMaxWidth().height(RulerH).background(Ink.Panel).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ZoomButton(Icons.Filled.Remove, "Zoom out") { zoomAbout(1f / 1.5f, ts.viewW / 2f) }
                Text("zoom", Modifier.weight(1f), fontSize = 10.sp, color = Ink.Dim, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                ZoomButton(Icons.Filled.Add, "Zoom in") { zoomAbout(1.5f, ts.viewW / 2f) }
            }
            Column(Modifier.weight(1f).fillMaxWidth().clipToBounds().verticalScroll(vScroll, enabled = false)) {
                p.tracks.forEach { t -> key(t.id) { TrackHeader(vm, t, t.id == vm.selectedId, a) } }
                Box(Modifier.fillMaxWidth().height(AddRowH).background(Ink.Panel), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).background(Ink.Raised)
                            .semantics { contentDescription = "Add track" }.clickable { a.onAdd() }.padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("+ Add track", fontSize = 13.sp, color = Ink.Accent) }
                }
                Spacer(Modifier.height(LaneH)) // room to scroll the last track up off the bottom controls
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            Column(Modifier.fillMaxSize()) {
                Ruler(vm, ts, p, rate, ::ppf)
                Box(
                    Modifier.weight(1f).fillMaxWidth().clipToBounds()
                        .onSizeChanged { ts.viewW = it.width; ts.viewH = it.height }
                        .pointerInput(Unit) {
                            val slop = viewConfiguration.touchSlop
                            val handlePx = 28.dp.toPx()
                            val extPx = 12.dp.toPx()
                            val insetPx = ClipInset.toPx()
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val pr = pS
                                val ppf0 = ppf()
                                val lane0 = ((down.position.y + vScroll.value) / laneHpx).toInt()
                                val frame0 = (down.position.x + ts.scrollX) / ppf0
                                val track = pr.tracks.getOrNull(lane0)
                                var hit: Clip? = null
                                var zone = 0
                                val yInLane = down.position.y + vScroll.value - lane0 * laneHpx
                                val inClipBand = yInLane >= insetPx && yInLane <= laneHpx - insetPx
                                // Only a clip that was already selected can be dragged; anything else scrolls.
                                val selAtDown = vm.selectedClipId
                                if (track != null && inClipBand) {
                                    val sel = track.clips.firstOrNull { it.id == vm.selectedClipId }
                                    if (sel != null) {
                                        val l = (sel.start * ppf0 - ts.scrollX).toFloat()
                                        val r = (sel.end * ppf0 - ts.scrollX).toFloat()
                                        val hw = min(handlePx, (r - l) / 3f)
                                        val x = down.position.x
                                        if (x >= l - extPx && x <= l + hw) { hit = sel; zone = -1 }
                                        else if (x >= r - hw && x <= r + extPx) { hit = sel; zone = 1 }
                                    }
                                    if (hit == null) hit = track.clips.lastOrNull { frame0 >= it.start && frame0 < it.end }
                                }
                                // Grabbing the playhead line (outside a trim handle) drags it: listen or record from any point.
                                val phX = (vm.positionFrames * ppf0 - ts.scrollX).toFloat()
                                val onPlayhead = zone == 0 && !vm.recording && abs(down.position.x - phX) <= 12.dp.toPx()
                                var mode = Drag.NONE
                                var pinchDist = 0f
                                var lastPos = down.position
                                val grid = vm.snapGrid(pr)
                                val minLen = vm.minClipLen()
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val pressed = ev.changes.filter { it.pressed }
                                    if (pressed.size >= 2) {
                                        if (mode != Drag.PINCH) {
                                            ts.preview = null
                                            mode = Drag.PINCH
                                            pinchDist = hypot(pressed[0].position.x - pressed[1].position.x, pressed[0].position.y - pressed[1].position.y)
                                        } else {
                                            val d = hypot(pressed[0].position.x - pressed[1].position.x, pressed[0].position.y - pressed[1].position.y)
                                            if (pinchDist > 8f && d > 8f) {
                                                zoomAbout(d / pinchDist, (pressed[0].position.x + pressed[1].position.x) / 2f)
                                                ts.follow = false
                                                pinchDist = d
                                            }
                                        }
                                        ev.changes.forEach { it.consume() }
                                        continue
                                    }
                                    val c = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.first()
                                    if (mode == Drag.PINCH) { if (!c.pressed) break else continue }
                                    if (!c.pressed) {
                                        when (mode) {
                                            Drag.NONE -> {
                                                if (hit != null) vm.selectClip(hit.id)
                                                else {
                                                    vm.selectClip(null)
                                                    if (track != null) vm.selectTrack(track.id)
                                                    if (!vm.playing) vm.seek(frame0.toLong())
                                                }
                                            }
                                            Drag.SCRUB -> vm.scrubEnd()
                                            Drag.MOVE, Drag.TRIM_L, Drag.TRIM_R -> {
                                                ts.preview?.let { vm.applyClipEdit(it.clipId, it.track, it.start, it.srcOffset, it.length) }
                                                ts.preview = null
                                            }
                                            else -> {}
                                        }
                                        break
                                    }
                                    val dx = c.position.x - down.position.x
                                    val dy = c.position.y - down.position.y
                                    if (mode == Drag.NONE) {
                                        if (hypot(dx, dy) <= slop) continue
                                        mode = when {
                                            onPlayhead -> Drag.SCRUB
                                            hit != null && zone == -1 -> Drag.TRIM_L
                                            hit != null && zone == 1 -> Drag.TRIM_R
                                            hit != null && hit.id == selAtDown -> Drag.MOVE
                                            else -> Drag.PAN
                                        }
                                    }
                                    val ppfNow = ppf()
                                    val df = (dx / ppfNow).toLong()
                                    when (mode) {
                                        Drag.SCRUB -> vm.scrub(((c.position.x.coerceIn(0f, size.width.toFloat()) + ts.scrollX) / ppfNow).toLong())
                                        Drag.PAN -> {
                                            val d = c.position - lastPos
                                            ts.scrollX = (ts.scrollX - d.x).coerceIn(0f, maxScroll())
                                            ts.follow = false
                                            vScroll.dispatchRawDelta(-d.y)
                                        }
                                        Drag.MOVE -> hit?.let { h ->
                                            val lane = ((c.position.y + vScroll.value) / laneHpx).toInt().coerceIn(0, max(0, pr.tracks.size - 1))
                                            val m = ClipOps.move(h, h.start + df, grid)
                                            ts.preview = ClipPreview(h.id, lane, m.start, h.srcOffset, h.length)
                                        }
                                        Drag.TRIM_L -> hit?.let { h ->
                                            val t = ClipOps.trimStart(h, h.start + df, minLen, grid)
                                            ts.preview = ClipPreview(h.id, lane0, t.start, t.srcOffset, t.length)
                                        }
                                        Drag.TRIM_R -> hit?.let { h ->
                                            val t = ClipOps.trimEnd(h, h.end + df, vm.fileFrames(h.wav, h.srcOffset + h.length), minLen, grid)
                                            ts.preview = ClipPreview(h.id, lane0, t.start, t.srcOffset, t.length)
                                        }
                                        else -> {}
                                    }
                                    lastPos = c.position
                                    c.consume()
                                }
                            }
                        },
                ) {
                    LanesCanvas(vm, ts, p, rate, vScroll::value, laneHpx, addRowPx, ::ppf)
                    val sel = vm.selectedClipId
                    val found = sel?.let { ClipOps.find(p.tracks, it) }
                    if (found != null) {
                        val (ti, clip) = found
                        ClipToolbar(vm, ts, clip, ti, laneHpx, vScroll::value, ::ppf)
                    }
                    if (p.tracks.isEmpty()) {
                        Text("Add a track, then press record.", Modifier.padding(16.dp), color = Ink.Dim, fontSize = 13.sp)
                    }
                }
            }
            // Playhead across ruler and lanes: only this tiny canvas redraws at the position rate.
            Canvas(Modifier.fillMaxSize()) {
                val x = (vm.positionFrames * ppf()).toFloat() - ts.scrollX
                if (x >= -2f && x <= size.width + 2f) {
                    drawLine(Ink.Text, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                    drawCircle(Ink.Accent, 5.dp.toPx(), Offset(x, 6.dp.toPx()))
                }
            }
        }
    }
}

@Composable
private fun ZoomButton(icon: ImageVector, desc: String, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(24.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(15.dp)).background(Ink.Raised), contentAlignment = Alignment.Center) {
            Icon(icon, desc, Modifier.size(18.dp), tint = Ink.Text)
        }
    }
}

@Composable
private fun Ruler(vm: StudioViewModel, ts: TimelineState, p: Project, rate: Int, ppf: () -> Double) {
    val tm = rememberTextMeasurer()
    val style = TextStyle(color = Ink.Dim, fontSize = 11.sp)
    val pS by rememberUpdatedState(p)
    Canvas(
        Modifier.fillMaxWidth().height(RulerH).pointerInput(Unit) {
            val grabPx = 22.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val pr = pS
                val k = ppf()
                // Clamp to the ruler: a finger past its edge must not map to frames outside the view.
                fun frameAt(x: Float) = ((x.coerceIn(0f, size.width.toFloat()) + ts.scrollX) / k).toLong()
                val hasLoop = pr.loopEnd - pr.loopStart >= 2048
                val xs = (pr.loopStart * k - ts.scrollX).toFloat()
                val xe = (pr.loopEnd * k - ts.scrollX).toFloat()
                val end = when {
                    !hasLoop -> -1
                    abs(down.position.x - xs) <= grabPx && abs(down.position.x - xs) <= abs(down.position.x - xe) -> 0
                    abs(down.position.x - xe) <= grabPx -> 1
                    else -> -1
                }
                val grid = vm.snapGrid(pr)
                if (end < 0) vm.scrub(frameAt(down.position.x)) else ts.loopPreview = longArrayOf(pr.loopStart, pr.loopEnd)
                while (true) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!c.pressed) break
                    val f = frameAt(c.position.x).coerceAtLeast(0)
                    if (end < 0) vm.scrub(f)
                    else ts.loopPreview?.let { lp ->
                        val s = ClipOps.snap(f, grid)
                        ts.loopPreview = if (end == 0) longArrayOf(min(s, lp[1] - 2048), lp[1]) else longArrayOf(lp[0], max(s, lp[0] + 2048))
                    }
                    c.consume()
                }
                if (end < 0) vm.scrubEnd() else {
                    ts.loopPreview?.let { vm.setLoopRegion(it[0], it[1]) }
                    ts.loopPreview = null
                }
            }
        },
    ) {
        drawRect(Ink.Panel)
        val k = ppf()
        val x0 = ts.scrollX
        val barPx = (rate * 60.0 * p.beatsPerBar / p.bpm * k).toFloat().coerceAtLeast(1f)
        val beatPx = barPx / p.beatsPerBar
        val every = ceil(48f / barPx).toInt().coerceAtLeast(1)
        // Loop band
        val lp = ts.loopPreview
        val ls = lp?.get(0) ?: p.loopStart
        val le = lp?.get(1) ?: p.loopEnd
        if (le - ls >= 2048) {
            val a = (ls * k - x0).toFloat()
            val b = (le * k - x0).toFloat()
            val on = p.loopOn || lp != null
            drawRect(Ink.Accent.copy(alpha = if (on) 0.35f else 0.14f), Offset(a, 0f), Size(b - a, size.height))
            drawRect(Ink.Accent, Offset(a, 0f), Size(5.dp.toPx(), size.height))
            drawRect(Ink.Accent, Offset(b - 5.dp.toPx(), 0f), Size(5.dp.toPx(), size.height))
        }
        var bar = floor(x0 / barPx).toInt().coerceAtLeast(0)
        while (bar * barPx - x0 <= size.width) {
            val x = bar * barPx - x0
            drawLine(Ink.Dim, Offset(x, size.height * 0.45f), Offset(x, size.height), 1.dp.toPx())
            // Measure unconstrained: drawText(tm, text, offset) limits width to the space right of the
            // offset, which goes negative near the edge while scrolling and crashes Compose.
            if (bar % every == 0) drawText(tm.measure("${bar + 1}", style), topLeft = Offset(x + 4.dp.toPx(), 2.dp.toPx()))
            if (beatPx >= 14.dp.toPx()) for (b in 1 until p.beatsPerBar) {
                val bx = x + b * beatPx
                drawLine(Ink.Line, Offset(bx, size.height * 0.7f), Offset(bx, size.height), 1.dp.toPx())
            }
            bar++
        }
    }
}

@Composable
private fun LanesCanvas(
    vm: StudioViewModel, ts: TimelineState, p: Project, rate: Int, vs: () -> Int,
    laneHpx: Float, addRowPx: Float, ppf: () -> Double,
) {
    Canvas(Modifier.fillMaxSize()) {
        val k = ppf()
        val x0 = ts.scrollX
        val x1 = x0 + size.width
        val vy = vs()
        val barPx = (rate * 60.0 * p.beatsPerBar / p.bpm * k).toFloat().coerceAtLeast(1f)
        val beatPx = barPx / p.beatsPerBar
        val pv = ts.preview
        val selId = vm.selectedClipId
        val top = ClipInset.toPx()
        val h = laneHpx - 2 * top
        p.tracks.forEachIndexed { i, t ->
            val y0 = i * laneHpx - vy
            if (y0 + laneHpx < 0 || y0 > size.height) return@forEachIndexed
            val col = trackColor(t.color)
            val selected = t.id == vm.selectedId
            drawRect(if (selected) col.copy(alpha = 0.07f) else Ink.Bg, Offset(0f, y0), Size(size.width, laneHpx))
            drawRect(Ink.Line, Offset(0f, y0 + laneHpx - 1.dp.toPx()), Size(size.width, 1.dp.toPx()))
            var bar = floor(x0 / barPx).toInt().coerceAtLeast(0)
            while (bar * barPx <= x1) {
                val x = bar * barPx - x0
                drawLine(Ink.Line, Offset(x, y0), Offset(x, y0 + laneHpx), 1.dp.toPx())
                if (beatPx >= 24.dp.toPx()) for (b in 1 until p.beatsPerBar) {
                    drawLine(Ink.Panel, Offset(x + b * beatPx, y0), Offset(x + b * beatPx, y0 + laneHpx), 1.dp.toPx())
                }
                bar++
            }
            for (c in t.clips) if (pv == null || pv.clipId != c.id) drawClip(vm, c, c.start, c.srcOffset, c.length, col, c.id == selId, k, x0, y0 + top, h)
            if (pv != null && pv.track == i) {
                val orig = ClipOps.find(p.tracks, pv.clipId)?.second
                if (orig != null) drawClip(vm, orig, pv.start, pv.srcOffset, pv.length, col, true, k, x0, y0 + top, h)
            }
        }
        // Loop region tint over the lanes
        val lp = ts.loopPreview
        val ls = lp?.get(0) ?: p.loopStart
        val le = lp?.get(1) ?: p.loopEnd
        if (le - ls >= 2048 && (p.loopOn || lp != null)) {
            val a = (ls * k - x0).toFloat()
            drawRect(Ink.Accent.copy(alpha = 0.07f), Offset(a, 0f), Size((le - ls) * k.toFloat(), size.height))
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawClip(
    vm: StudioViewModel, c: Clip, start: Long, srcOff: Long, len: Long, col: Color, selected: Boolean,
    k: Double, x0: Float, top: Float, h: Float,
) {
    val left = (start * k - x0).toFloat()
    val w = (len * k).toFloat()
    if (left + w < 0 || left > size.width) return
    val r = CornerRadius(6.dp.toPx())
    drawRoundRect(col.copy(alpha = if (selected) 0.5f else 0.28f), Offset(left, top), Size(w, h), r)
    val info = vm.wavs[c.wav]
    if (info != null && info.peaks.isNotEmpty()) {
        val mid = top + h / 2
        val maxAmp = h / 2 - 3.dp.toPx()
        val colW = 2.dp.toPx()
        val fpp = 1.0 / k // frames per pixel
        var x = max(0f, floor(left / colW) * colW)
        val xEnd = min(size.width, left + w)
        val peaks = info.peaks
        while (x < xEnd) {
            val f0 = srcOff + ((x - left) * fpp).toLong().coerceAtLeast(0)
            val f1 = srcOff + ((x + colW - left) * fpp).toLong()
            val i0 = (f0 / PEAK_FRAMES).toInt().coerceIn(0, peaks.size - 1)
            val i1 = ((f1 - 1) / PEAK_FRAMES).toInt().coerceIn(i0, peaks.size - 1)
            var m = 0f
            for (i in i0..i1) if (peaks[i] > m) m = peaks[i]
            val amp = (m * 1.8f).coerceAtMost(1f) * maxAmp
            drawLine(col, Offset(x + colW / 2, mid - amp - 0.5f), Offset(x + colW / 2, mid + amp + 0.5f), colW * 0.7f)
            x += colW
        }
    }
    if (c.fadeIn) drawLine(Color.White.copy(alpha = 0.8f), Offset(left, top + h), Offset(left + 14.dp.toPx(), top), 1.5.dp.toPx())
    if (c.fadeOut) drawLine(Color.White.copy(alpha = 0.8f), Offset(left + w, top + h), Offset(left + w - 14.dp.toPx(), top), 1.5.dp.toPx())
    if (selected) {
        drawRoundRect(Color.White, Offset(left, top), Size(w, h), r, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
        val hw = min(6.dp.toPx(), w / 4)
        drawRoundRect(Color.White, Offset(left, top), Size(hw, h), CornerRadius(3.dp.toPx()))
        drawRoundRect(Color.White, Offset(left + w - hw, top), Size(hw, h), CornerRadius(3.dp.toPx()))
    }
}

/** Floating toolbar above the selected clip; positioned in the layout phase so scrolling doesn't recompose it. */
@Composable
private fun ClipToolbar(
    vm: StudioViewModel, ts: TimelineState, clip: Clip, trackIndex: Int, laneHpx: Float, vs: () -> Int, ppf: () -> Double,
) {
    val density = LocalDensity.current
    val tbW = with(density) { 256.dp.toPx() }
    val tbH = with(density) { 48.dp.toPx() }
    val minLen = vm.minClipLen()
    val canSplit by remember(clip) { derivedStateOf { vm.positionFrames - clip.start >= minLen && clip.end - vm.positionFrames >= minLen } }
    var repeatMenu by remember { mutableStateOf(false) }
    Row(
        Modifier
            .offset {
                val k = ppf()
                val l = (clip.start * k - ts.scrollX).toFloat()
                val w = (clip.length * k).toFloat()
                val x = (l + w / 2 - tbW / 2).coerceIn(4f, max(4f, ts.viewW - tbW - 4f))
                val laneTop = trackIndex * laneHpx - vs()
                val above = laneTop - tbH - 2f
                IntOffset(x.toInt(), (if (above >= 0f) above else laneTop + laneHpx - 6f).toInt())
            }
            .graphicsLayer { alpha = if (ts.preview != null) 0f else 1f }
            .clip(RoundedCornerShape(24.dp)).background(Ink.Hi).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToolBtn(Icons.Filled.Delete, "Delete clip", true) { vm.deleteSelectedClip() }
        ToolBtn(Icons.Filled.ContentCopy, "Duplicate clip", true) { vm.duplicateSelectedClip() }
        ToolBtn(Icons.Filled.ContentCut, "Split at playhead", canSplit) { vm.splitSelectedClip() }
        Box {
            ToolBtn(Icons.Filled.Repeat, "Repeat clip", true) { repeatMenu = true }
            DropdownMenu(repeatMenu, { repeatMenu = false }) {
                for (n in listOf(2, 4, 8)) DropdownMenuItem({ Text("Repeat x$n") }, { repeatMenu = false; vm.repeatSelectedClip(n) })
            }
        }
        ToolBtn(Icons.Filled.Gradient, "Fades", true) { vm.toggleFadesSelectedClip() }
    }
}

@Composable
private fun ToolBtn(icon: ImageVector, desc: String, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, desc, Modifier.size(22.dp), tint = if (enabled) Ink.Text else Ink.Line)
    }
}
