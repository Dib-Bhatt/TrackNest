package com.tracknest.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

private fun configName(c: Int) = when (c) {
    AudioConfig.EXCLUSIVE_FLOAT -> "exclusive float"
    AudioConfig.EXCLUSIVE_I16 -> "exclusive 16-bit"
    AudioConfig.EXCLUSIVE_OUT_SHARED_IN -> "exclusive out / shared in"
    AudioConfig.SHARED -> "shared"
    else -> "not running"
}

@Composable
fun SettingsDialog(vm: StudioViewModel, onCalibrate: () -> Unit, onClose: () -> Unit) {
    val p = vm.project ?: return
    val s = vm.status
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Audio settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Record with phone mic", fontSize = 14.sp, modifier = androidx.compose.ui.Modifier.weight(1f))
                    androidx.compose.material3.Switch(vm.usePhoneMic, { vm.changeUsePhoneMic(it) }, enabled = !vm.recording)
                }
                Text("On: the phone's own mic, even with earphones plugged in (best for guitar near the phone). Off: the earphones' mic.", fontSize = 12.sp, color = Ink.Dim)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Noise reduction", fontSize = 14.sp, modifier = androidx.compose.ui.Modifier.weight(1f))
                    androidx.compose.material3.Switch(vm.noiseReduction, { vm.changeNoiseReduction(it) })
                }
                Text("Cuts rumble below 80 Hz and lowers hiss between notes.", fontSize = 12.sp, color = Ink.Dim)
                TextButton(onClick = { vm.boostQuietLayers() }, enabled = !vm.recording) { Text("Boost quiet layers") }
                Text("Latency offset: %+d ms".format(p.manualOffsetMs.roundToInt()), fontSize = 14.sp)
                Slider(p.manualOffsetMs, { vm.setManualOffset(it.roundToInt().toFloat()) }, valueRange = -50f..50f, steps = 99)
                Text("Moves new takes earlier (+) or later (-) if they sound off the beat.", fontSize = 12.sp, color = Ink.Dim)
                Text(
                    String.format(Locale.US, "Monitor latency %.1f ms, callback load %.0f%%, %s", s.monitorMs, s.load * 100, configName(s.config)),
                    fontSize = 12.sp, color = Ink.Dim,
                )
                Row {
                    TextButton(onClick = { vm.reoptimize() }, enabled = !vm.optimizing && !vm.playing && !vm.recording) { Text("Re-optimize audio") }
                    TextButton(onClick = { onClose(); onCalibrate() }) { Text("Calibrate") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
    )
}
