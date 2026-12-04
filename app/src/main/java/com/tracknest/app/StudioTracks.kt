package com.tracknest.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.sqrt

val LaneH = 128.dp

class TrackActions(
    val onFx: (String) -> Unit,
    val onRename: (Track) -> Unit,
    val onDelete: (Track) -> Unit,
    val onClear: (Track) -> Unit,
    val onAdd: () -> Unit,
)

private val ON_FLAGS = intArrayOf(
    FxParam.GATE_ON, FxParam.COMP_ON, FxParam.EQ_ON, FxParam.AMP_ON, FxParam.DELAY_ON, FxParam.REVERB_ON, FxParam.CHORUS_ON,
    FxParam.WAH_ON, FxParam.BOOST_ON, FxParam.OD_ON, FxParam.DIST_ON, FxParam.FUZZ_ON, FxParam.OCT_ON, FxParam.PHASER_ON,
    FxParam.FLANGER_ON, FxParam.TREM_ON, FxParam.VIB_ON, FxParam.LOFI_ON, FxParam.ACOUSTIC_ON,
)

fun fxActive(t: Track) = ON_FLAGS.any { t.fx[it] > 0.5f }

@Composable
fun TrackHeader(vm: StudioViewModel, t: Track, selected: Boolean, a: TrackActions, modifier: Modifier = Modifier) {
    val col = trackColor(t.color)
    var menu by remember { mutableStateOf(false) }
    Box(
        modifier.fillMaxWidth().height(LaneH)
            .background(if (selected) col.copy(alpha = 0.14f) else Ink.Panel)
            .pointerInput(t.id) { detectTapGestures(onTap = { vm.selectTrack(t.id) }, onLongPress = { menu = true }) },
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(if (selected) col else Color.Transparent))
        Column(Modifier.fillMaxSize().padding(start = Sp.s, end = Sp.xs)) {
            Row(Modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                TypeIcon(t.type, col, 18.dp)
                Spacer(Modifier.width(6.dp))
                Text(t.name, Modifier.weight(1f), color = col, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Box(Modifier.size(48.dp).clickable { menu = true }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.MoreVert, "Track menu for ${t.name}", Modifier.size(20.dp), tint = Ink.Dim)
                    DropdownMenu(menu, { menu = false }) {
                        PanRow(vm, t, col, Modifier.width(260.dp).height(48.dp).padding(horizontal = 12.dp))
                        DropdownMenuItem({ Text("Rename") }, { menu = false; a.onRename(t) })
                        DropdownMenuItem({ Text("Duplicate (settings only)") }, { menu = false; vm.duplicateTrack(t.id) })
                        DropdownMenuItem({ Text("Clear audio") }, { menu = false; a.onClear(t) }, enabled = t.clips.isNotEmpty())
                        DropdownMenuItem({ Text("Delete track") }, { menu = false; a.onDelete(t) })
                    }
                }
            }
            Row(Modifier.height(32.dp), verticalAlignment = Alignment.CenterVertically) {
                MiniSlider(
                    gainToFader(t.gain), 0f..1f, col, Modifier.weight(1f).semantics { contentDescription = "Volume ${t.name}" },
                    default = FADER_0DB, onChange = { vm.setGain(t.id, faderToGain(it)) },
                )
                Text(
                    if (t.gain <= 0.0001f) "off" else "%+.0f".format(java.util.Locale.US, 20 * kotlin.math.log10(t.gain)),
                    Modifier.width(30.dp), fontSize = 10.sp, color = Ink.Dim, textAlign = androidx.compose.ui.text.style.TextAlign.End,
                )
            }
            Row(Modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                val fx = fxActive(t)
                val label = t.fxPreset.ifEmpty { if (fx) "Custom" else "No Fx" }
                Box(
                    Modifier.weight(1f).height(48.dp)
                        .semantics { contentDescription = "Effects for ${t.name}: $label" }
                        .clickable { vm.selectTrack(t.id); a.onFx(t.id) },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Box(
                        Modifier.height(28.dp).clip(RoundedCornerShape(14.dp)).background(if (fx) col.copy(alpha = 0.28f) else Ink.Raised).padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = if (fx) col else Ink.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                SmallToggle("M", "Mute ${t.name}", t.mute, Ink.Warn) { vm.setMute(t.id, !t.mute) }
                SmallToggle("S", "Solo ${t.name}", t.solo, Ink.Accent) { vm.setSolo(t.id, !t.solo) }
            }
        }
    }
}

/** 32 dp visual inside a 48 dp touch target. */
@Composable
fun SmallToggle(label: String, desc: String, on: Boolean, color: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).semantics { contentDescription = desc }.clickable(role = Role.Switch, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(if (on) color else Ink.Raised), contentAlignment = Alignment.Center) {
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (on) Ink.OnAccent else Ink.Dim)
        }
    }
}
