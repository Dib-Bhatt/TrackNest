package com.tracknest.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date
import java.util.Random

private fun duration(p: Project): String {
    if (p.lengthFrames <= 0 || p.sampleRate <= 0) return "empty"
    val s = p.lengthFrames / p.sampleRate
    return "%d:%02d".format(s / 60, s % 60)
}

/** The launcher icon art on its gradient tile. */
@Composable
fun Logo(size: Int = 48) {
    Box(
        Modifier.size(size.dp).clip(Radius.card)
            .background(Brush.linearGradient(listOf(Color(0xFF9D7CFF), Color(0xFF4B2FD6)))),
        contentAlignment = Alignment.Center,
    ) {
        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(size.dp).scale(1.55f))
    }
}

/** Generated thumbnail: card art seeded by the project id, plus one bar per track in the track colours. */
@Composable
private fun Thumb(p: Project) {
    val seed = remember(p.id) { p.id.hashCode().toLong() }
    val base = trackColor(Math.floorMod(seed.toInt(), PALETTE_SIZE))
    Canvas(Modifier.size(72.dp).clip(Radius.card)) {
        drawArt(base, seed)
        val r = Random(seed)
        val n = p.tracks.size.coerceAtMost(5)
        val bh = size.height * 0.1f
        for (i in 0 until n) {
            val y = size.height * 0.2f + i * (bh * 1.6f)
            val w = size.width * (0.35f + 0.5f * r.nextFloat())
            drawRoundRect(trackColor(p.tracks[i].color).copy(alpha = 0.9f), Offset(size.width * 0.12f, y), Size(w, bh), CornerRadius(bh / 2))
        }
    }
}

@Composable
fun ProjectsScreen(vm: StudioViewModel, host: SnackbarHostState, onBackup: () -> Unit = {}, onRestore: () -> Unit = {}) {
    var creating by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Project?>(null) }
    Scaffold(
        containerColor = Ink.Bg,
        snackbarHost = { SnackbarHost(host) },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { creating = true }, containerColor = Ink.Accent, contentColor = Ink.OnAccent) {
                Icon(Icons.Filled.Add, null)
                Spacer(Modifier.width(Sp.s))
                Text("New project", fontWeight = FontWeight.SemiBold)
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Row(Modifier.padding(horizontal = Sp.l, vertical = Sp.l), verticalAlignment = Alignment.CenterVertically) {
                Logo(48)
                Spacer(Modifier.width(Sp.m))
                Column(Modifier.weight(1f)) {
                    Text("TrackNest", fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text("Record, layer, mix", fontSize = 12.sp, color = Ink.Dim)
                }
                Box {
                    IconBtn(androidx.compose.material.icons.Icons.Filled.MoreVert, "Backup options") { more = true }
                    androidx.compose.material3.DropdownMenu(more, { more = false }) {
                        androidx.compose.material3.DropdownMenuItem({ Text("Back up projects") }, { more = false; onBackup() }, enabled = vm.projects.isNotEmpty())
                        androidx.compose.material3.DropdownMenuItem({ Text("Restore projects") }, { more = false; onRestore() })
                    }
                }
            }
            if (vm.projects.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(Sp.l), contentAlignment = Alignment.Center) {
                    Text("No projects yet. Create one to start recording.", color = Ink.Dim, fontSize = 14.sp)
                }
            } else {
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = Sp.l)) {
                    items(vm.projects, key = { it.id }) { p ->
                        Row(
                            Modifier.padding(vertical = 6.dp).fillMaxWidth().clip(Radius.hero).background(Ink.Panel)
                                .semantics { contentDescription = "Open project ${p.name}" }
                                .clickable { vm.openProject(p) }.padding(Sp.m),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Thumb(p)
                            Spacer(Modifier.width(Sp.m))
                            Column(Modifier.weight(1f)) {
                                Text(p.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(Sp.xs))
                                Text("${p.tracks.size} ${if (p.tracks.size == 1) "track" else "tracks"}  ·  ${duration(p)}", fontSize = 12.sp, color = Ink.Dim)
                                Text(DateFormat.getDateInstance().format(Date(p.createdAt)), fontSize = 12.sp, color = Ink.Dim)
                            }
                            IconBtn(Icons.Filled.Delete, "Delete project ${p.name}", Ink.Dim) { deleting = p }
                        }
                    }
                    item { Spacer(Modifier.height(88.dp)) }
                }
            }
        }
    }
    if (creating) NameDialog("New project", "Untitled", { creating = false }) { vm.createProject(it); creating = false }
    deleting?.let { p ->
        ConfirmDialog("Delete project?", "\"${p.name}\" and all its recordings will be deleted permanently.", "Delete", { deleting = null }) {
            vm.deleteProject(p); deleting = null
        }
    }
}
