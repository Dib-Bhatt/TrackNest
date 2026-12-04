package com.tracknest.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

private class SliderDef(val label: String, val param: Int, val fmt: (Float) -> String, val showIf: ((FloatArray) -> Boolean)? = null)
private class ChoiceDef(val label: String, val param: Int, val options: List<String>)

/** [onParam] < 0 means the module has no on/off switch (the cabinet). */
private class ModuleDef(val title: String, val onParam: Int, val choices: List<ChoiceDef>, val sliders: List<SliderDef>)

private fun f(fmt: String): (Float) -> String = { String.format(Locale.US, fmt, it) }
private val pct: (Float) -> String = { String.format(Locale.US, "%.0f%%", it * 100) }

private val AMP_TYPES = listOf("Clean", "Crunch", "Lead", "Bass", "Chime", "Plexi", "Hi-gain", "Metal", "Jazz")
private val CAB_TYPES = listOf("Direct", "1x12 open", "2x12", "4x12", "Bass 8x10")

// Chain order matches the engine: Gate, Wah, Comp, Boost, OD, Dist, Fuzz, Octaver, Amp, Cab, Acoustic, EQ, Mod fx, Lo-fi, Delay, Reverb.
private val MODULES: List<ModuleDef> = with(FxParam) {
    listOf(
        ModuleDef("Gate", GATE_ON, emptyList(), listOf(SliderDef("Threshold", GATE_THRESH_DB, f("%.0f dB")))),
        ModuleDef("Wah", WAH_ON, listOf(ChoiceDef("Mode", WAH_MODE, listOf("Auto", "Fixed"))), listOf(
            SliderDef("Sensitivity", WAH_SENS, pct, { it[WAH_MODE] < 0.5f }), SliderDef("Position", WAH_POS, pct, { it[WAH_MODE] >= 0.5f }),
            SliderDef("Resonance", WAH_Q, f("%.1f")),
        )),
        ModuleDef("Compressor", COMP_ON, emptyList(), listOf(
            SliderDef("Threshold", COMP_THRESH_DB, f("%.0f dB")), SliderDef("Ratio", COMP_RATIO, f("%.1f : 1")), SliderDef("Makeup", COMP_MAKEUP_DB, f("+%.0f dB")),
        )),
        ModuleDef("Boost", BOOST_ON, emptyList(), listOf(SliderDef("Gain", BOOST_DB, f("+%.0f dB")))),
        ModuleDef("Overdrive", OD_ON, emptyList(), listOf(SliderDef("Drive", OD_DRIVE, pct), SliderDef("Tone", OD_TONE, pct), SliderDef("Level", OD_LEVEL, pct))),
        ModuleDef("Distortion", DIST_ON, emptyList(), listOf(SliderDef("Drive", DIST_DRIVE, pct), SliderDef("Tone", DIST_TONE, pct), SliderDef("Level", DIST_LEVEL, pct))),
        ModuleDef("Fuzz", FUZZ_ON, listOf(ChoiceDef("Type", FUZZ_TYPE, listOf("Silicon", "Germanium", "Octave up"))), listOf(
            SliderDef("Fuzz", FUZZ_FUZZ, pct), SliderDef("Tone", FUZZ_TONE, pct), SliderDef("Level", FUZZ_LEVEL, pct),
        )),
        ModuleDef("Octaver", OCT_ON, emptyList(), listOf(SliderDef("Sub octave", OCT_SUB, pct), SliderDef("Dry", OCT_DRY, pct))),
        ModuleDef("Amp", AMP_ON, listOf(ChoiceDef("Model", AMP_TYPE, AMP_TYPES)), listOf(SliderDef("Drive", AMP_DRIVE, pct), SliderDef("Tone", AMP_TONE, pct), SliderDef("Level", AMP_LEVEL, pct))),
        ModuleDef("Cabinet", -1, listOf(ChoiceDef("Speaker", CAB_TYPE, CAB_TYPES)), emptyList()),
        ModuleDef("Acoustic sim", ACOUSTIC_ON, emptyList(), listOf(SliderDef("Body", ACOUSTIC_BODY, pct), SliderDef("Brightness", ACOUSTIC_BRIGHT, pct))),
        ModuleDef("EQ", EQ_ON, emptyList(), listOf(
            SliderDef("High-pass", HPF_HZ, { if (it <= 20.5f) "Off" else String.format(Locale.US, "%.0f Hz", it) }),
            SliderDef("Low", EQ_LOW_DB, f("%+.1f dB")), SliderDef("Mid", EQ_MID_DB, f("%+.1f dB")), SliderDef("High", EQ_HIGH_DB, f("%+.1f dB")),
        )),
        ModuleDef("Chorus", CHORUS_ON, emptyList(), listOf(SliderDef("Rate", CHORUS_RATE_HZ, f("%.1f Hz")), SliderDef("Depth", CHORUS_DEPTH, pct), SliderDef("Mix", CHORUS_MIX, pct))),
        ModuleDef("Phaser", PHASER_ON, emptyList(), listOf(SliderDef("Rate", PHASER_RATE, f("%.2f Hz")), SliderDef("Depth", PHASER_DEPTH, pct), SliderDef("Feedback", PHASER_FEEDBACK, pct))),
        ModuleDef("Flanger", FLANGER_ON, emptyList(), listOf(
            SliderDef("Rate", FLANGER_RATE, f("%.2f Hz")), SliderDef("Depth", FLANGER_DEPTH, pct), SliderDef("Feedback", FLANGER_FEEDBACK, f("%+.2f")), SliderDef("Mix", FLANGER_MIX, pct),
        )),
        ModuleDef("Tremolo", TREM_ON, listOf(ChoiceDef("Shape", TREM_SHAPE, listOf("Sine", "Square"))), listOf(SliderDef("Rate", TREM_RATE, f("%.1f Hz")), SliderDef("Depth", TREM_DEPTH, pct))),
        ModuleDef("Vibrato", VIB_ON, emptyList(), listOf(SliderDef("Rate", VIB_RATE, f("%.1f Hz")), SliderDef("Depth", VIB_DEPTH, pct))),
        ModuleDef("Lo-fi", LOFI_ON, emptyList(), listOf(SliderDef("Bit depth", LOFI_BITS, f("%.0f bit")), SliderDef("Rate reduce", LOFI_RATE_REDUCE, f("%.0f x")), SliderDef("Mix", LOFI_MIX, pct))),
        ModuleDef("Delay", DELAY_ON, listOf(ChoiceDef("Type", DELAY_TYPE, listOf("Digital", "Tape", "Ping-pong"))), listOf(
            SliderDef("Time", DELAY_MS, f("%.0f ms")), SliderDef("Feedback", DELAY_FEEDBACK, pct), SliderDef("Mix", DELAY_MIX, pct),
        )),
        ModuleDef("Reverb", REVERB_ON, listOf(ChoiceDef("Type", REVERB_TYPE, listOf("Room", "Hall", "Plate", "Spring"))), listOf(SliderDef("Size", REVERB_SIZE, pct), SliderDef("Mix", REVERB_MIX, pct))),
    )
}

/** Module editor: every stage in chain order, each collapsible with an on/off switch. Edits are live, saved, and one undo step per drag. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FxPanel(vm: StudioViewModel, trackId: String, onPresets: () -> Unit, onClose: () -> Unit) {
    val t = vm.project?.tracks?.firstOrNull { it.id == trackId }
    var expanded by remember { mutableStateOf(setOf<String>()) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Ink.Panel) {
        if (t == null) { Text("Track not found", Modifier.padding(Sp.l)); return@ModalBottomSheet }
        val col = trackColor(t.color)
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = Sp.l).padding(bottom = Sp.l)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TypeIcon(t.type, col, 22.dp)
                Spacer(Modifier.width(Sp.s))
                Column(Modifier.weight(1f)) {
                    Text("Edit effects", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text("${t.name}  ·  ${t.fxPreset.ifEmpty { "Custom" }}", fontSize = 12.sp, color = col)
                }
                Pill("Presets", false, "Back to presets", col, onPresets)
            }
            Spacer(Modifier.height(Sp.s))
            for (m in MODULES) {
                val noSwitch = m.onParam < 0
                val on = noSwitch || t.fx[m.onParam] > 0.5f
                val open = m.title in expanded
                Column(
                    Modifier.padding(vertical = Sp.xs).fillMaxWidth().clip(Radius.card).background(Ink.Raised)
                        .border(1.dp, if (on && !noSwitch) col.copy(alpha = 0.55f) else Ink.Line, Radius.card),
                ) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .semantics { contentDescription = "${m.title}, ${if (open) "collapse" else "expand"}" }
                            .clickable { expanded = if (open) expanded - m.title else expanded + m.title }
                            .padding(start = Sp.l, end = Sp.m),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(m.title, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        if (noSwitch) {
                            Text(CAB_TYPES[t.fx[FxParam.CAB_TYPE].toInt().coerceIn(0, CAB_TYPES.size - 1)], fontSize = 12.sp, color = Ink.Dim, modifier = Modifier.padding(end = Sp.s))
                        } else {
                            Text(if (open) "Hide" else "Edit", fontSize = 12.sp, color = Ink.Dim, modifier = Modifier.padding(end = Sp.s))
                            Switch(on, {
                                vm.setFx(t.id, m.onParam, if (it) 1f else 0f)
                                if (it) expanded = expanded + m.title
                            }, Modifier.semantics { contentDescription = "${m.title} on or off" })
                        }
                    }
                    if (open) Column(Modifier.padding(start = Sp.l, end = Sp.l, bottom = Sp.s)) {
                        for (c in m.choices) {
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Sp.xs)) {
                                val cur = t.fx[c.param].toInt().coerceIn(0, c.options.size - 1)
                                c.options.forEachIndexed { i, label -> Pill(label, i == cur, "${c.label}: $label", col) { vm.setFx(t.id, c.param, i.toFloat()) } }
                            }
                        }
                        for (s in m.sliders) {
                            if (s.showIf?.invoke(t.fx) == false) continue
                            val r = Fx.RANGES[s.param]
                            val v = t.fx[s.param].coerceIn(r.start, r.endInclusive)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(s.label, Modifier.weight(1f), fontSize = 13.sp, color = Ink.Dim)
                                Text(s.fmt(v), fontSize = 13.sp)
                            }
                            Slider(v, { vm.setFx(t.id, s.param, it) }, Modifier.semantics { contentDescription = "${m.title} ${s.label}" }, valueRange = r.start..r.endInclusive)
                        }
                    }
                }
            }
        }
    }
}
