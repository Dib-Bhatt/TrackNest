package com.tracknest.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** While a take runs: the armed lane enlarged, live waveform scrolling past a fixed centred playhead. */
@Composable
fun RecordingView(vm: StudioViewModel, p: Project, modifier: Modifier = Modifier) {
    val t = p.tracks.firstOrNull { it.id == vm.recTrackId }
    val col = trackColor(t?.color ?: 0)
    val rate = vm.engineRate.coerceAtLeast(1)
    Column(modifier.fillMaxSize().background(Ink.Bg), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (t != null) TypeIcon(t.type, col, 22.dp)
            Spacer(Modifier.width(8.dp))
            Text(t?.name ?: "Recording", Modifier.weight(1f), color = col, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Box(Modifier.size(10.dp).clip(CircleShape).background(Ink.Rec))
            Spacer(Modifier.width(6.dp))
            Text("REC", color = Ink.Rec, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
        Spacer(Modifier.weight(0.1f))
        Box(Modifier.fillMaxWidth().fillMaxHeight(0.45f).padding(horizontal = 8.dp).clip(RoundedCornerShape(12.dp)).background(Ink.Panel)) {
            Canvas(Modifier.fillMaxSize()) {
                val n = vm.liveCount
                val buf = vm.livePeakBuf
                val cx = size.width / 2
                val mid = size.height / 2
                val pxPerSec = 90.dp.toPx()
                val ppp = pxPerSec / (rate / PEAK_FRAMES.toFloat()) // px per peak
                drawLine(Ink.Line, Offset(0f, mid), Offset(cx, mid), 1.dp.toPx())
                val colW = 2.dp.toPx()
                var x = 0f
                while (x < cx && n > 0) {
                    val idx0 = n - (cx - x) / ppp
                    val i0 = floor(idx0).toInt()
                    val i1 = floor(idx0 + colW / ppp).toInt()
                    if (i1 >= 0 && i0 < n) {
                        var m = 0f
                        for (i in max(i0, 0)..min(i1, n - 1)) if (buf[i] > m) m = buf[i]
                        val amp = (m * 2.2f).coerceAtMost(1f) * (mid - 6.dp.toPx())
                        drawLine(col, Offset(x + colW / 2, mid - amp - 0.5f), Offset(x + colW / 2, mid + amp + 0.5f), colW * 0.7f)
                    }
                    x += colW
                }
                drawLine(Ink.Text, Offset(cx, 0f), Offset(cx, size.height), 2.dp.toPx())
            }
            CountInHint(vm, p)
        }
        Spacer(Modifier.weight(0.1f))
        ElapsedText(vm, rate)
        Spacer(Modifier.weight(0.1f))
        Box(
            Modifier.size(84.dp).clip(CircleShape).background(Ink.Rec).clickable { vm.toggleRecord() },
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.size(30.dp).clip(RoundedCornerShape(5.dp)).background(Color.White)) }
        Text("Stop", Modifier.padding(top = 6.dp), color = Ink.Dim, fontSize = 12.sp)
        Spacer(Modifier.weight(0.3f))
    }
}

@Composable
private fun CountInHint(vm: StudioViewModel, p: Project) {
    val waiting by remember { derivedStateOf { vm.liveCount == 0 } }
    if (waiting && p.countInBars > 0) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Count-in...", color = Ink.Dim, fontSize = 16.sp) }
    }
}

@Composable
private fun ElapsedText(vm: StudioViewModel, rate: Int) {
    val tenths by remember(rate) { derivedStateOf { vm.liveCount.toLong() * PEAK_FRAMES * 10 / rate } }
    Text(
        "%02d:%02d.%d".format(tenths / 600, (tenths / 10) % 60, tenths % 10),
        fontSize = 40.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
    )
}
