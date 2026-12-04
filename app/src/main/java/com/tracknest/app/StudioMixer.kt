package com.tracknest.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.pow
import kotlin.math.sqrt

/** Layer volume fader position 0..1, linear in dB from -36 to +24 dB (far left = silent). */
fun gainToFader(g: Float) = if (g <= 0.0001f) 0f else ((20f * kotlin.math.log10(g) + 36f) / 60f).coerceIn(0f, 1f)
fun faderToGain(s: Float) = if (s <= 0.005f) 0f else 10f.pow((s * 60f - 36f) / 20f)
const val FADER_0DB = 0.6f

/** Pan -1..1 shown as -100..+100: "L 30", "C", "R 40". */
fun panLabel(p: Float): String {
    val v = kotlin.math.round(p * 100f).toInt()
    return when { v == 0 -> "C"; v < 0 -> "L ${-v}"; else -> "R $v" }
}

/** Pan slider (centre-filled, double-tap = C) with its L/C/R readout; same look as the volume slider. */
@Composable
fun PanRow(vm: StudioViewModel, t: Track, col: Color, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text("Pan", Modifier.width(30.dp), fontSize = 11.sp, color = Ink.Dim)
        MiniSlider(
            t.pan, -1f..1f, col,
            Modifier.weight(1f).semantics { contentDescription = "Pan ${t.name}, ${panLabel(t.pan)}" },
            fromCenter = true, default = 0f,
            onChange = { vm.setPan(t.id, kotlin.math.round(it * 100f) / 100f) },
        )
        Text(panLabel(t.pan), Modifier.width(38.dp), fontSize = 11.sp, color = Ink.Text, textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

/** Per-track volume, pan, mute, solo and a level meter; meters are polled only while this sheet is open. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MixerSheet(vm: StudioViewModel, onClose: () -> Unit) {
    DisposableEffect(Unit) { vm.levelsWanted = true; onDispose { vm.levelsWanted = false } }
    val p = vm.project ?: return
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Ink.Panel) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 20.dp)) {
            Text("Mixer", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = Sp.s))
            if (p.tracks.isEmpty()) Text("No tracks yet.", color = Ink.Dim)
            p.tracks.forEachIndexed { i, t ->
                val col = trackColor(t.color)
                Row(Modifier.fillMaxWidth().padding(vertical = Sp.xs), verticalAlignment = Alignment.CenterVertically) {
                    TypeIcon(t.type, col, 18.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(t.name, Modifier.width(78.dp), color = col, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Column(Modifier.weight(1f)) {
                        MiniSlider(gainToFader(t.gain), 0f..1f, col, Modifier.fillMaxWidth(), default = FADER_0DB, onChange = { vm.setGain(t.id, faderToGain(it)) })
                        PanRow(vm, t, col, Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.width(8.dp))
                    Canvas(Modifier.width(6.dp).height(48.dp)) {
                        drawRect(Ink.Line)
                        val l = sqrt(vm.trackLevels.getOrElse(i) { 0f }.coerceIn(0f, 1f))
                        drawRect(if (l > 0.97f) Ink.Rec else col, Offset(0f, size.height * (1 - l)), Size(size.width, size.height * l))
                    }
                    SmallToggle("M", "Mute ${t.name}", t.mute, Ink.Warn) { vm.setMute(t.id, !t.mute) }
                    SmallToggle("S", "Solo ${t.name}", t.solo, Ink.Accent) { vm.setSolo(t.id, !t.solo) }
                }
            }
            Text("Top slider: volume. Pan: L 100 … C … R 100. Double-tap a slider to reset.", fontSize = 11.sp, color = Ink.Dim, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

