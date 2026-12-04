package com.tracknest.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onOk(text) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun ConfirmDialog(title: String, body: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(action) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun Banner(text: String, error: Boolean = false, action: String? = null, onAction: () -> Unit = {}, action2: String? = null, onAction2: () -> Unit = {}) {
    Surface(
        color = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f).padding(vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
            if (action != null) TextButton(onClick = onAction) { Text(action) }
            if (action2 != null) TextButton(onClick = onAction2) { Text(action2) }
        }
    }
}

/**
 * Thin horizontal slider (32 dp tall) for dense track headers. Drag or tap to set; double-tap resets to [default].
 * [fromCenter] fills the bar from the middle, for pan.
 */
@Composable
fun MiniSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    color: Color,
    modifier: Modifier = Modifier,
    fromCenter: Boolean = false,
    default: Float? = null,
    onChange: (Float) -> Unit,
    onDone: () -> Unit = {},
) {
    var w by remember { mutableFloatStateOf(1f) }
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val pad = with(LocalDensity.current) { 8.dp.toPx() }
    fun at(x: Float) = range.start + ((x - pad) / (w - 2 * pad).coerceAtLeast(1f)).coerceIn(0f, 1f) * (range.endInclusive - range.start)
    Canvas(
        modifier.height(32.dp).onSizeChanged { w = it.width.toFloat() }
            // The knob jumps to the finger on touch-down and follows it (no slop, no relative dragging).
            // A quick second tap resets to [default].
            .pointerInput(range, default) {
                var lastUp = -1000L
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    var t = down.uptimeMillis
                    val d = default
                    if (d != null && t - lastUp < 300) {
                        change(d)
                    } else {
                        change(at(down.position.x))
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            t = c.uptimeMillis
                            if (!c.pressed) break
                            c.consume()
                            change(at(c.position.x))
                        }
                    }
                    lastUp = t
                    done()
                }
            },
    ) {
        val cy = size.height / 2
        val tw = size.width - 2 * pad
        val x = pad + ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f) * tw
        val sw = 3.dp.toPx()
        drawLine(Ink.Line, Offset(pad, cy), Offset(pad + tw, cy), sw, StrokeCap.Round)
        drawLine(color, Offset(if (fromCenter) pad + tw / 2 else pad, cy), Offset(x, cy), sw, StrokeCap.Round)
        drawCircle(color, 6.dp.toPx(), Offset(x, cy))
    }
}

/** Simple original vector icons: mic, electric guitar, bass, waveform. */
@Composable
fun TypeIcon(type: TrackType, color: Color, size: Dp = 20.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val stroke = Stroke(width = s * 0.09f, cap = StrokeCap.Round)
        when (type) {
            TrackType.VOICE -> {
                drawRoundRect(color, Offset(s * .34f, s * .04f), Size(s * .32f, s * .52f), CornerRadius(s * .16f))
                drawArc(color, 0f, 180f, false, Offset(s * .2f, s * .22f), Size(s * .6f, s * .5f), style = stroke)
                drawLine(color, Offset(s * .5f, s * .72f), Offset(s * .5f, s * .94f), s * .09f, StrokeCap.Round)
                drawLine(color, Offset(s * .32f, s * .94f), Offset(s * .68f, s * .94f), s * .09f, StrokeCap.Round)
            }
            TrackType.GUITAR, TrackType.BASS -> rotate(40f, Offset(s / 2, s / 2)) {
                val bass = type == TrackType.BASS
                val neckTop = if (bass) 0f else s * .08f
                drawCircle(color, s * (if (bass) .18f else .21f), Offset(s * .5f, s * .78f))
                drawCircle(color, s * (if (bass) .12f else .15f), Offset(s * .5f, s * .56f))
                drawRect(color, Offset(s * .46f, neckTop + s * .06f), Size(s * .08f, s * .5f - neckTop))
                drawRoundRect(color, Offset(s * .42f, neckTop), Size(s * .16f, s * .12f), CornerRadius(s * .03f))
            }
            TrackType.AUDIO_IMPORT -> {
                val hs = floatArrayOf(.35f, .7f, 1f, .55f, .8f, .3f)
                for (i in hs.indices) {
                    val x = s * (.1f + i * .16f)
                    val a = hs[i] * s * .42f
                    drawLine(color, Offset(x, s / 2 - a), Offset(x, s / 2 + a), s * .1f, StrokeCap.Round)
                }
            }
        }
    }
}

fun typeLabel(type: TrackType) = when (type) {
    TrackType.VOICE -> "Voice"; TrackType.GUITAR -> "Guitar"; TrackType.BASS -> "Bass"; TrackType.AUDIO_IMPORT -> "Audio"
}
