package com.tracknest.app

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin

/** Favourite preset names, kept in SharedPreferences. */
class FavStore(context: Context) {
    private val prefs = context.getSharedPreferences("tracknest", Context.MODE_PRIVATE)
    var names by mutableStateOf(prefs.getStringSet("fx_favs", emptySet())?.toSet() ?: emptySet())
        private set

    fun toggle(name: String) {
        names = if (name in names) names - name else names + name
        prefs.edit().putStringSet("fx_favs", names).apply()
    }
}

/** The user's saved tones (full param set each), kept in the same app-private SharedPreferences. */
class ToneStore(context: Context) {
    private val prefs = context.getSharedPreferences("tracknest", Context.MODE_PRIVATE)
    var tones by mutableStateOf(MyToneCodec.decode(prefs.getString("my_tones", null)))
        private set

    private fun put(list: List<FxPreset>) {
        tones = list
        prefs.edit().putString("my_tones", MyToneCodec.encode(list)).apply()
    }

    /** Saves (or overwrites by name) and returns the stored tone. Built-in names get " (mine)" so labels stay unambiguous. */
    fun save(name: String, category: FxCategory, fx: FloatArray): FxPreset {
        var n = name.trim().take(40).ifEmpty { "My tone" }
        if (Presets.byName(n) != null) n = "$n (mine)"
        val p = FxPreset(n, fx.indices.associateWith { fx[it] }, category, null)
        put(tones.filter { it.name != n } + p)
        return p
    }

    fun delete(name: String) = put(tones.filter { it.name != name })

    fun rename(old: String, new: String) {
        val n = new.trim().take(40)
        if (n.isEmpty() || tones.any { it.name == n } || Presets.byName(n) != null) return
        put(tones.map { if (it.name == old) FxPreset(n, it.params, it.category, null) else it })
    }
}

private enum class FxTab(val label: String) { FAVORITES("Favorites"), MINE("My tones"), GUITAR("Guitar"), BASS("Bass"), VOCAL("Vocal"), ACOUSTIC("Acoustic") }

/** Bottom sheet to pick a preset for one track. Tap applies it (one undo step); the star toggles favourite. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FxBrowser(vm: StudioViewModel, trackId: String, onEdit: () -> Unit, onClose: () -> Unit) {
    val t = vm.project?.tracks?.firstOrNull { it.id == trackId }
    val ctx = LocalContext.current
    val favs = remember { FavStore(ctx.applicationContext) }
    val mine = remember { ToneStore(ctx.applicationContext) }
    var saving by remember { mutableStateOf(false) }
    var toneMenu by remember { mutableStateOf<FxPreset?>(null) }
    var renaming by remember { mutableStateOf<FxPreset?>(null) }
    var tab by remember {
        mutableStateOf(when (t?.type) { TrackType.BASS -> FxTab.BASS; TrackType.GUITAR -> FxTab.GUITAR; else -> FxTab.VOCAL })
    }
    var genre by remember { mutableStateOf<Genre?>(null) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Ink.Panel) {
        if (t == null) { Text("Track not found", Modifier.padding(Sp.l)); return@ModalBottomSheet }
        val col = trackColor(t.color)
        val list = when (tab) {
            FxTab.FAVORITES -> (Presets.all + mine.tones).filter { it.name in favs.names }
            FxTab.MINE -> mine.tones
            FxTab.GUITAR -> Presets.guitar.filter { genre == null || it.genre == genre }
            FxTab.BASS -> Presets.bass
            FxTab.VOCAL -> Presets.voice
            FxTab.ACOUSTIC -> Presets.acoustic
        }
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).navigationBarsPadding()) {
            Row(Modifier.padding(horizontal = Sp.l), verticalAlignment = Alignment.CenterVertically) {
                TypeIcon(t.type, col, 22.dp)
                Spacer(Modifier.width(Sp.s))
                Text("Effects", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(Sp.s))
                Text(t.name, color = col, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Sp.m), horizontalArrangement = Arrangement.spacedBy(Sp.xs)) {
                for (x in FxTab.values()) Pill(x.label, tab == x, "${x.label} presets") { tab = x }
            }
            if (tab == FxTab.GUITAR) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Sp.m), horizontalArrangement = Arrangement.spacedBy(Sp.xs)) {
                    Pill("All", genre == null, "All genres") { genre = null }
                    for (g in Genre.values()) Pill(g.label, genre == g, "${g.label} genre", Color(g.color)) { genre = if (genre == g) null else g }
                }
            }
            if (list.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        when (tab) {
                            FxTab.FAVORITES -> "Tap the star on a preset to keep it here."
                            FxTab.MINE -> "Shape a sound with Edit, then tap Save tone."
                            else -> "Nothing here yet."
                        },
                        color = Ink.Dim, fontSize = 14.sp,
                    )
                }
            } else {
                LazyVerticalGrid(
                    GridCells.Adaptive(148.dp), Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(Sp.m),
                    horizontalArrangement = Arrangement.spacedBy(Sp.m), verticalArrangement = Arrangement.spacedBy(Sp.m),
                ) {
                    items(list, key = { it.name }) { pr ->
                        val custom = tab == FxTab.MINE
                        PresetCard(
                            pr, t.fxPreset == pr.name, pr.name in favs.names, { vm.applyPreset(t.id, pr) },
                            { if (custom) toneMenu = pr else favs.toggle(pr.name) }, custom,
                        )
                    }
                }
            }
            SelectedRow(vm, t, col, onEdit) { saving = true }
        }
    }
    if (saving && t != null) NameDialog("Save tone", t.fxPreset.ifEmpty { "My tone" }, { saving = false }) { name ->
        saving = false
        vm.applyPreset(t.id, mine.save(name, Presets.categoryFor(t.type), t.fx))
        tab = FxTab.MINE
    }
    toneMenu?.let { tm ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { toneMenu = null },
            title = { Text(tm.name) },
            text = { Text("Rename or delete this saved tone. Tracks already using it keep their sound.") },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { toneMenu = null; renaming = tm }) { Text("Rename") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { toneMenu = null; mine.delete(tm.name) }) { Text("Delete", color = Ink.Rec) } },
        )
    }
    renaming?.let { rn ->
        NameDialog("Rename tone", rn.name, { renaming = null }) { mine.rename(rn.name, it); renaming = null }
    }
}

@Composable
private fun PresetCard(p: FxPreset, selected: Boolean, fav: Boolean, onApply: () -> Unit, onStar: () -> Unit, custom: Boolean = false) {
    val shape = Radius.card
    Column(
        Modifier.fillMaxWidth().clip(shape).background(Ink.Raised)
            .border(if (selected) 2.dp else 1.dp, if (selected) Color(p.color) else Ink.Line, shape)
            .semantics { contentDescription = "${p.name}, apply preset" }.clickable(onClick = onApply),
    ) {
        Box(Modifier.fillMaxWidth().height(84.dp)) {
            PresetArt(p, Modifier.fillMaxSize())
            Box(Modifier.align(Alignment.TopEnd).size(48.dp).clickable(onClick = onStar), contentAlignment = Alignment.Center) {
                if (custom) Icon(Icons.Filled.MoreVert, "Rename or delete ${p.name}", Modifier.size(22.dp), tint = Color.White.copy(alpha = 0.85f))
                else Icon(
                    if (fav) Icons.Filled.Star else Icons.Filled.StarBorder,
                    if (fav) "Remove ${p.name} from favorites" else "Add ${p.name} to favorites",
                    Modifier.size(22.dp), tint = if (fav) Ink.Warn else Color.White.copy(alpha = 0.85f),
                )
            }
            if (selected) Box(Modifier.align(Alignment.BottomStart).padding(Sp.s).size(22.dp).clip(CircleShape).background(Color(p.color)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Check, null, Modifier.size(14.dp), tint = Color.Black)
            }
        }
        Column(Modifier.padding(horizontal = Sp.m, vertical = Sp.s)) {
            Text(p.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(p.genre?.label ?: p.category.label, fontSize = 11.sp, color = Ink.Dim, maxLines = 1)
        }
    }
}

@Composable
private fun SelectedRow(vm: StudioViewModel, t: Track, col: Color, onEdit: () -> Unit, onSave: () -> Unit) {
    val blend = t.fx[FxParam.BLEND]
    Column(Modifier.fillMaxWidth().background(Ink.Raised).padding(horizontal = Sp.l, vertical = Sp.s)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Selected", fontSize = 11.sp, color = Ink.Dim)
                Text(t.fxPreset.ifEmpty { "Custom" }, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = col, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Pill("Save tone", false, "Save this sound as my tone", col, onSave)
            Spacer(Modifier.width(Sp.xs))
            Pill("Edit", false, "Edit effect modules", col, onEdit)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Blend", fontSize = 12.sp, color = Ink.Dim, modifier = Modifier.width(44.dp))
            val r = Fx.RANGES[FxParam.BLEND]
            Slider(blend, { vm.setFx(t.id, FxParam.BLEND, it) }, Modifier.weight(1f).semantics { contentDescription = "Effect blend" }, valueRange = r.start..r.endInclusive)
            Text(String.format(Locale.US, "%.0f%%", blend * 100), fontSize = 12.sp, modifier = Modifier.width(40.dp))
        }
    }
}

/** Original card artwork: a gradient plus waves, rings, stripes or dots, all derived from the preset name and genre colour. */
@Composable
fun PresetArt(p: FxPreset, modifier: Modifier = Modifier) {
    val seed = remember(p.name, p.color) { (p.name.hashCode().toLong() shl 8) xor p.color }
    val base = Color(p.color)
    Canvas(modifier) { drawArt(base, seed) }
}

internal fun DrawScope.drawArt(base: Color, seed: Long) {
    val r = Random(seed)
    val w = size.width
    val h = size.height
    val dark = lerp(base, Color.Black, 0.72f)
    val mid = lerp(base, Color.Black, 0.45f)
    val a = r.nextFloat()
    drawRect(Brush.linearGradient(listOf(mid, dark), Offset(w * a, 0f), Offset(w * (1 - a), h)))
    val glow = Offset(w * (0.15f + 0.7f * r.nextFloat()), h * (0.2f + 0.6f * r.nextFloat()))
    drawCircle(Brush.radialGradient(listOf(base.copy(alpha = 0.55f), Color.Transparent), glow, w * 0.55f), w * 0.55f, glow)
    val light = lerp(base, Color.White, 0.35f)
    when (Math.floorMod(seed.hashCode(), 4)) {
        0 -> for (i in 0 until 4) { // waves
            val amp = h * (0.08f + 0.12f * r.nextFloat())
            val freq = 1f + 2.5f * r.nextFloat()
            val ph = r.nextFloat() * 6.28f
            val y0 = h * (0.25f + 0.17f * i)
            val path = Path()
            var x = 0f
            while (x <= w) {
                val y = y0 + amp * sin((x / w) * freq * 2 * PI.toFloat() + ph)
                if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
                x += 4f
            }
            drawPath(path, light.copy(alpha = 0.18f + 0.07f * i), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        }
        1 -> for (i in 0 until 5) { // rings
            val c = Offset(w * r.nextFloat(), h * r.nextFloat())
            val rad = h * (0.15f + 0.5f * r.nextFloat())
            if (i % 2 == 0) drawCircle(light.copy(alpha = 0.14f), rad, c) else drawCircle(light.copy(alpha = 0.4f), rad, c, style = Stroke(2.dp.toPx()))
        }
        2 -> rotate(-20f + 40f * r.nextFloat(), Offset(w / 2, h / 2)) { // stripes
            val sw = 6.dp.toPx() + 10.dp.toPx() * r.nextFloat()
            var x = -w
            while (x < w * 2) {
                drawRect(light.copy(alpha = 0.13f), Offset(x, -h), Size(sw, h * 3))
                x += sw * 2
            }
        }
        else -> { // dot grid with a ring
            val step = 12.dp.toPx()
            var y = step / 2
            while (y < h) {
                var x = step / 2
                while (x < w) {
                    val d = (x / w + y / h) * 0.5f
                    drawCircle(light.copy(alpha = 0.10f + 0.3f * d), 1.6.dp.toPx(), Offset(x, y))
                    x += step
                }
                y += step
            }
            drawCircle(light.copy(alpha = 0.45f), h * 0.32f, Offset(w * (0.3f + 0.4f * r.nextFloat()), h * 0.55f), style = Stroke(2.dp.toPx()))
        }
    }
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.35f))))
}
