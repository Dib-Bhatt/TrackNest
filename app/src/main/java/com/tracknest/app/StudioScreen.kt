package com.tracknest.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioScreen(vm: StudioViewModel, host: SnackbarHostState, onPickAudio: () -> Unit) {
    val p = vm.project ?: return
    BackHandler { vm.closeProject() }
    var renaming by remember { mutableStateOf(false) }
    var showCal by remember { mutableStateOf(false) }
    var showBpm by remember { mutableStateOf(false) }
    var showTuner by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    var showMixer by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    val ts = remember { TimelineState() }
    var fxFor by remember { mutableStateOf<String?>(null) }
    var editFor by remember { mutableStateOf<String?>(null) }
    var renamingTrack by remember { mutableStateOf<Track?>(null) }
    var deleting by remember { mutableStateOf<Track?>(null) }
    var clearing by remember { mutableStateOf<Track?>(null) }

    val actions = TrackActions(
        onFx = { fxFor = it },
        onRename = { renamingTrack = it },
        onDelete = { deleting = it },
        onClear = { clearing = it },
        onAdd = { showAdd = true },
    )

    Scaffold(
        containerColor = Ink.Bg,
        snackbarHost = { SnackbarHost(host) },
        bottomBar = {
            StudioControls(vm, p, onFx = { fxFor = it }, onMixer = { showMixer = true }, onTuner = { showTuner = true }, onRecord = { vm.toggleRecord() })
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (!vm.recording) TopBar(vm, p, onTuner = { showTuner = true }, onRename = { renaming = true }, onSettings = { showSettings = true })
            if (!vm.recording) TimeAndOptions(vm, p, onBpm = { showBpm = true })
            if (!vm.micGranted) Banner("Microphone permission was denied, so recording is disabled.", true)
            when (vm.route) {
                Route.BLUETOOTH -> Banner("Bluetooth adds unavoidable delay to what you hear. Recordings are still synced. Use wired earphones for live monitoring.")
                Route.SPEAKER -> Banner("Speaker output: live monitoring is off to avoid feedback. Plug in headphones to monitor.")
                Route.WIRED -> {}
            }
            vm.rateWarning?.let { Banner(it, true) }
            if (vm.optimizing) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    Text("Optimizing audio...", fontSize = 12.sp, color = Ink.Dim)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            if (vm.engineReady && !vm.latencyKnown && (vm.route == Route.BLUETOOTH || vm.probeFailed)) {
                Banner("Latency not tested for this output — recordings may be off.", action = "Test now", onAction = { showCal = true })
            }
            vm.importing?.let { prog ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    Text("Importing audio...", fontSize = 12.sp, color = Ink.Dim)
                    LinearProgressIndicator(progress = { prog }, Modifier.fillMaxWidth())
                }
            }
            if (vm.exporting) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    Text("Rendering mix...", fontSize = 12.sp, color = Ink.Dim)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            if (vm.recording) RecordingView(vm, p, Modifier.weight(1f).fillMaxWidth())
            else StudioTimeline(vm, ts, p, actions, Modifier.weight(1f).fillMaxWidth())
        }
    }

    if (renaming) NameDialog("Rename project", p.name, { renaming = false }) { vm.renameProject(it); renaming = false }
    if (showMixer) MixerSheet(vm) { showMixer = false }
    if (showSettings) SettingsDialog(vm, { showCal = true }) { showSettings = false }
    if (showCal) CalibrateDialog(vm) { showCal = false }
    if (showBpm) BpmDialog(vm) { showBpm = false }
    if (showTuner) TunerDialog(vm) { showTuner = false }
    fxFor?.let { id -> FxBrowser(vm, id, onEdit = { fxFor = null; editFor = id }) { fxFor = null } }
    editFor?.let { id -> FxPanel(vm, id, onPresets = { editFor = null; fxFor = id }) { editFor = null } }
    renamingTrack?.let { t -> NameDialog("Rename track", t.name, { renamingTrack = null }) { vm.renameTrack(t.id, it); renamingTrack = null } }
    deleting?.let { t ->
        ConfirmDialog("Delete track?", "\"${t.name}\" and its recording will be deleted permanently.", "Delete", { deleting = null }) {
            vm.deleteTrack(t.id); deleting = null
        }
    }
    clearing?.let { t ->
        ConfirmDialog("Clear audio?", "The recording on \"${t.name}\" will be deleted. The track and its Fx stay.", "Clear", { clearing = null }) {
            vm.clearAudio(t.id); clearing = null
        }
    }
    if (showAdd) {
        ModalBottomSheet(onDismissRequest = { showAdd = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Ink.Panel) {
            Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
                Text("Add track", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                AddRow(TrackType.VOICE, "Voice / Audio", "Microphone or any sound source") { showAdd = false; vm.addTrack(TrackType.VOICE) }
                AddRow(TrackType.GUITAR, "Guitar", "Electric guitar via the headset jack, with amp and Fx") { showAdd = false; vm.addTrack(TrackType.GUITAR) }
                AddRow(TrackType.BASS, "Bass", "Bass guitar with DI and bass amp presets") { showAdd = false; vm.addTrack(TrackType.BASS) }
                AddRow(TrackType.AUDIO_IMPORT, "Import audio file", "Place a file from your phone at the playhead") { showAdd = false; onPickAudio() }
            }
        }
    }
}

@Composable
private fun AddRow(type: TrackType, title: String, sub: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        TypeIcon(type, Ink.Accent, 28.dp)
        Spacer(Modifier.width(16.dp))
        Column {
            Text(title, fontSize = 16.sp)
            Text(sub, fontSize = 12.sp, color = Ink.Dim)
        }
    }
}

@Composable
private fun TopBar(vm: StudioViewModel, p: Project, onTuner: () -> Unit, onRename: () -> Unit, onSettings: () -> Unit) {
    var more by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = Sp.xs), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Icons.AutoMirrored.Filled.ArrowBack, "Back to projects") { vm.closeProject() }
        Column(Modifier.weight(1f).clickable(onClick = onRename).padding(horizontal = Sp.xs, vertical = Sp.xs)) {
            Text(p.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            StatusReadout(vm)
        }
        IconBtn(Icons.AutoMirrored.Filled.Undo, "Undo", if (vm.canUndo) Ink.Text else Ink.Dim, enabled = vm.canUndo) { vm.undo() }
        IconBtn(Icons.AutoMirrored.Filled.Redo, "Redo", if (vm.canRedo) Ink.Text else Ink.Dim, enabled = vm.canRedo) { vm.redo() }
        var exp by remember { mutableStateOf(false) }
        Box {
            IconBtn(Icons.Filled.FileDownload, "Export mix", Ink.Text, enabled = !vm.exporting && p.tracks.isNotEmpty()) { exp = true }
            DropdownMenu(exp, { exp = false }) {
                DropdownMenuItem({ Text("Export WAV (lossless)") }, { exp = false; vm.export(false) })
                DropdownMenuItem({ Text("Export MP4") }, { exp = false; vm.export(true) })
            }
        }
        Box {
            IconBtn(Icons.Filled.MoreVert, "More options") { more = true }
            DropdownMenu(more, { more = false }) {
                DropdownMenuItem({ Text("Tuner") }, { more = false; onTuner() })
                DropdownMenuItem({ Text("Audio settings") }, { more = false; onSettings() })
            }
        }
    }
}
