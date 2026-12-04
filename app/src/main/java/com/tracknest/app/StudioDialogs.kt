package com.tracknest.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs

@Composable
fun CalibrateDialog(vm: StudioViewModel, onClose: () -> Unit) {
    var started by remember { mutableStateOf(false) }
    // Close automatically once the blocking calibration finishes.
    LaunchedEffect(vm.calibrating) { if (started && !vm.calibrating) onClose() }
    AlertDialog(
        onDismissRequest = { if (!vm.calibrating) onClose() },
        title = { Text("Calibrate latency") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    vm.calibrating -> Text("Calibrating... keep still and quiet.")
                    vm.route == Route.WIRED -> {
                        Text("Unplug the guitar; hold an earbud against the mic, then press Start. A short test sound will play.")
                        Text(
                            "Guitar adapter occupying the headset jack? Then you can't calibrate with earphones. " +
                                "Choose \"Use reported latency\" to trust the value the phone reports.",
                            fontSize = 13.sp, color = Ink.Dim,
                        )
                    }
                    else -> Text("Go somewhere quiet and put the phone down, then press Start. A short test sound will play from the speaker.")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { started = true; vm.calibrate() }, enabled = !vm.calibrating && vm.micGranted) { Text("Start") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { vm.useReportedLatency(); onClose() }, enabled = !vm.calibrating) { Text("Use reported latency") }
                TextButton(onClick = onClose, enabled = !vm.calibrating) { Text("Close") }
            }
        },
    )
}

@Composable
fun BpmDialog(vm: StudioViewModel, onClose: () -> Unit) {
    val p = vm.project ?: return
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Metronome") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Click on", Modifier.weight(1f))
                    Switch(p.metronomeOn, { vm.setMetronome(it) })
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { vm.setBpm(p.bpm - 1) }) { Text("-", fontSize = 24.sp) }
                    Text("${p.bpm} BPM", Modifier.width(110.dp), fontSize = 22.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    TextButton(onClick = { vm.setBpm(p.bpm + 1) }) { Text("+", fontSize = 24.sp) }
                }
                Slider(p.bpm.toFloat(), { vm.setBpm(it.toInt()) }, valueRange = 40f..240f)
                Text("Beats per bar", fontSize = 12.sp, color = Ink.Dim)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (n in listOf(2, 3, 4, 5, 6, 7)) {
                        FilterChip(p.beatsPerBar == n, { vm.setBeatsPerBar(n) }, { Text("$n") })
                    }
                }
                Text("Click volume", fontSize = 12.sp, color = Ink.Dim)
                Slider(p.clickVolume, { vm.setClickVolume(it) }, valueRange = 0f..1f)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
    )
}

@Composable
fun TunerDialog(vm: StudioViewModel, onClose: () -> Unit) {
    // The tuner needs the engine's input running; it works with monitoring on or off.
    DisposableEffect(Unit) { vm.setTuner(true); onDispose { vm.setTuner(false) } }
    var hz by remember { mutableFloatStateOf(0f) }
    var misses by remember { mutableIntStateOf(99) }
    LaunchedEffect(Unit) {
        while (true) {
            val h = vm.readTunerHz()
            if (h > 0f) { hz = h; misses = 0 } else if (misses < 99) misses++
            delay(100) // ~10 reads/s
        }
    }
    val note = if (misses <= 5 && hz > 0f) noteFor(hz) else null // hold the last note for ~0.5 s of silence
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Tuner") },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!vm.micGranted) Text("Microphone permission is needed.", color = Ink.Warn)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(note?.name ?: "--", fontSize = 56.sp, fontWeight = FontWeight.Bold,
                        color = if (note != null && abs(note.cents) < 5f) Ink.Accent else Ink.Text)
                    if (note != null) Text("${note.octave}", Modifier.padding(bottom = 10.dp), fontSize = 20.sp, color = Ink.Dim)
                }
                Canvas(Modifier.fillMaxWidth().height(36.dp)) {
                    val cy = size.height / 2
                    val half = size.width / 2
                    drawLine(Ink.Line, Offset(0f, cy), Offset(size.width, cy), 4.dp.toPx(), StrokeCap.Round)
                    for (c in listOf(-50, -25, 0, 25, 50)) {
                        val x = half + c / 50f * half
                        val len = if (c == 0) size.height * 0.5f else size.height * 0.28f
                        drawLine(Ink.Dim, Offset(x, cy - len / 2), Offset(x, cy + len / 2), 1.5.dp.toPx())
                    }
                    if (note != null) {
                        val x = half + note.cents.coerceIn(-50f, 50f) / 50f * half
                        drawLine(if (abs(note.cents) < 5f) Ink.Accent else Ink.Warn, Offset(x, 2.dp.toPx()), Offset(x, size.height - 2.dp.toPx()), 4.dp.toPx(), StrokeCap.Round)
                    }
                }
                Text(
                    if (note != null) String.format(Locale.US, "%.1f Hz   %+.0f cents", hz, note.cents) else "Play a note",
                    fontFamily = FontFamily.Monospace, fontSize = 14.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text("Standard tuning: E  A  D  G  B  E", fontSize = 12.sp, color = Ink.Dim)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}
