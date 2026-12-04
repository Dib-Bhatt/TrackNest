package com.tracknest.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AvTimer
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/** Bottom area: input row (gain + meter), instrument row (monitor, tuner, +Fx) and the transport. */
@Composable
fun StudioControls(vm: StudioViewModel, p: Project, onFx: (String) -> Unit, onMixer: () -> Unit, onTuner: () -> Unit, onRecord: () -> Unit) {
    val sel = vm.selectedTrack()
    val idle = !vm.recording
    Surface(color = Ink.Panel, shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Sp.m, vertical = Sp.xs)) {
            Row(Modifier.height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("IN", fontSize = 11.sp, color = Ink.Dim, modifier = Modifier.width(24.dp))
                // Slider is linear in dB: -12..+36 dB (the phone mic often needs +20..+30 dB for guitar).
                MiniSlider(
                    ((20 * log10(vm.inputGain.coerceAtLeast(0.25f)) + 12f) / 48f).coerceIn(0f, 1f), 0f..1f, Ink.Accent,
                    Modifier.weight(1f).semantics { contentDescription = "Input gain" }, default = 0.25f,
                    onChange = { vm.changeInputGain(10f.pow((it * 48f - 12f) / 20f)) },
                )
                androidx.compose.material3.TextButton(onClick = { vm.autoLevel() }, enabled = !vm.autoLeveling && idle) {
                    Text(if (vm.autoLeveling) "…" else "Auto", fontSize = 11.sp)
                }
                val g = vm.inputGain
                Text(
                    if (g < 0.001f) "-inf dB" else String.format(Locale.US, "%+.1f dB", 20 * log10(g)),
                    Modifier.width(62.dp).padding(start = Sp.xs), fontSize = 11.sp, color = Ink.Dim, fontFamily = FontFamily.Monospace,
                )
                Canvas(Modifier.width(64.dp).height(8.dp).semantics { contentDescription = "Input level" }) {
                    drawRoundRect(Ink.Line, cornerRadius = CornerRadius(4.dp.toPx()))
                    val l = sqrt(vm.inputLevel.coerceIn(0f, 1f))
                    drawRoundRect(if (vm.clipping) Ink.Rec else Ink.Accent, size = Size(size.width * l, size.height), cornerRadius = CornerRadius(4.dp.toPx()))
                }
                Box(Modifier.padding(start = Sp.s).size(10.dp).clip(CircleShape).background(if (vm.clipping) Ink.Rec else Ink.Line))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Icons.Filled.Headphones, if (vm.monitoring) "Monitor on" else "Monitor off", if (vm.monitoring) Ink.OnAccent else Ink.Text, if (vm.monitoring) Ink.Accent else Ink.Raised) {
                    vm.setMonitor(!vm.monitoring)
                }
                IconBtn(Icons.Filled.GraphicEq, "Tuner", Ink.Text, Ink.Raised, idle, onTuner)
                Spacer(Modifier.weight(1f))
                if (sel != null) {
                    Text(sel.name, fontSize = 12.sp, color = trackColor(sel.color), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, false))
                    Spacer(Modifier.width(Sp.s))
                    Pill("+Fx", false, "Effects for ${sel.name}", trackColor(sel.color)) { onFx(sel.id) }
                } else Text("Select a track for Fx", fontSize = 12.sp, color = Ink.Dim)
            }
            Row(Modifier.fillMaxWidth().padding(top = Sp.xs), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                RoundButton(48, Ink.Raised, idle, onMixer, "Mixer") { Icon(Icons.Filled.Tune, null, tint = Ink.Text) }
                RoundButton(48, Ink.Raised, idle, { vm.returnToStart() }, "Back to start") { Icon(Icons.Filled.SkipPrevious, null, tint = Ink.Text) }
                RoundButton(48, Ink.Raised, idle, { vm.skipBar(-1) }, "Back one bar") { Icon(Icons.Filled.FastRewind, null, tint = Ink.Text) }
                RoundButton(64, Ink.Rec, vm.micGranted, onRecord, if (vm.recording) "Stop recording" else "Record") {
                    Box(
                        Modifier.size(if (vm.recording) 22.dp else 26.dp)
                            .clip(if (vm.recording) RoundedCornerShape(4.dp) else CircleShape).background(Color.White),
                    )
                }
                RoundButton(56, Ink.Hi, idle, { vm.togglePlay() }, if (vm.playing) "Pause" else "Play") {
                    Icon(if (vm.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, Modifier.size(32.dp), tint = Ink.Text)
                }
                RoundButton(48, Ink.Raised, idle, { vm.skipBar(1) }, "Forward one bar") { Icon(Icons.Filled.FastForward, null, tint = Ink.Text) }
            }
        }
    }
}

/** Time and bar.beat, then loop, metronome, BPM, count-in and snap. Only the time text reads the playhead. */
@Composable
fun TimeAndOptions(vm: StudioViewModel, p: Project, onBpm: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = Sp.l), verticalAlignment = Alignment.CenterVertically) {
        TimeText(vm, p)
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Icons.Filled.Loop, if (p.loopOn) "Loop on" else "Loop off", if (p.loopOn) Ink.OnAccent else Ink.Text, if (p.loopOn) Ink.Accent else Color.Transparent) { vm.toggleLoop() }
            IconBtn(Icons.Filled.AvTimer, if (p.metronomeOn) "Metronome on" else "Metronome off", if (p.metronomeOn) Ink.OnAccent else Ink.Text, if (p.metronomeOn) Ink.Accent else Color.Transparent) {
                vm.setMetronome(!p.metronomeOn)
            }
            Pill("${p.bpm} BPM", false, "Tempo ${p.bpm} BPM, tap to change", onClick = onBpm)
            Pill(if (p.countInBars == 0) "Count-in" else "Count ${p.countInBars}", p.countInBars > 0, "Count-in bars") { vm.cycleCountIn() }
            Pill("Snap", p.snapToGrid, "Snap to grid") { vm.toggleSnap() }
        }
    }
}

@Composable
private fun TimeText(vm: StudioViewModel, p: Project) {
    val rate = vm.engineRate
    // Tenths of a second only: the text recomposes 10x/s instead of at the position rate.
    val tenths by remember(rate) { derivedStateOf { if (rate > 0) vm.positionFrames.coerceAtLeast(0) * 10 / rate else 0L } }
    Column(Modifier.widthIn96()) {
        Text("%02d:%02d.%d".format(tenths / 600, (tenths / 10) % 60, tenths % 10), fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        Text(
            "Bar " + formatBarBeat(tenths * rate / 10, rate, p.bpm, p.beatsPerBar), fontSize = 11.sp, color = Ink.Dim, fontFamily = FontFamily.Monospace,
        )
    }
}

private fun Modifier.widthIn96() = this.heightIn(min = 40.dp).width(104.dp)

/** Small status line: monitor latency, callback load, and xruns only when there are some. */
@Composable
fun StatusReadout(vm: StudioViewModel, modifier: Modifier = Modifier) {
    val s = vm.status
    Text(
        String.format(Locale.US, "%.0f ms  ·  %.0f%% cpu", s.monitorMs, s.load * 100) + if (vm.xruns > 0) "  ·  ${vm.xruns} xr" else "",
        modifier, fontSize = 10.sp, color = if (vm.xruns > 0) Ink.Warn else Ink.Dim, fontFamily = FontFamily.Monospace, maxLines = 1,
    )
}

@Composable
fun RoundButton(size: Int, color: Color, enabled: Boolean, onClick: () -> Unit, desc: String, content: @Composable () -> Unit) {
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(if (enabled) color else color.copy(alpha = 0.35f))
            .semantics { contentDescription = desc }.clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}
