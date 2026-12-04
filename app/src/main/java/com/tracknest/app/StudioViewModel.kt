package com.tracknest.app

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

enum class Route { SPEAKER, WIRED, BLUETOOTH }

/** Decoded-once facts about a WAV: frame count, rate and a base-resolution waveform (one peak per [PEAK_FRAMES]). */
class WavInfo(val frames: Long, val rate: Int, val peaks: FloatArray)

const val PEAK_FRAMES = 256

/** [known] = the user calibrated this route or chose to trust the reported latency. */
data class LatencyInfo(
    val reportedMs: Double = 0.0,
    val compMs: Double = 0.0,
    val calibrated: Boolean = false,
    val known: Boolean = false,
)

/** Live engine numbers for the status readout. */
data class StatusInfo(val monitorMs: Double = 0.0, val load: Float = 0f, val config: Int = -1)

const val MAX_TRACKS = 16
private const val NO_CFG = Int.MIN_VALUE

fun formatTime(frames: Long, rate: Int): String {
    val tenths = if (rate > 0) frames.coerceAtLeast(0) * 10 / rate else 0L
    return "%02d:%02d.%d".format(tenths / 600, (tenths / 10) % 60, tenths % 10)
}

/** Bar.beat (1-based) for a frame position. */
fun formatBarBeat(frames: Long, rate: Int, bpm: Int, beatsPerBar: Int): String {
    if (rate <= 0) return "1.1"
    val beat = (frames.coerceAtLeast(0) * bpm / (60L * rate))
    return "${beat / beatsPerBar + 1}.${beat % beatsPerBar + 1}"
}

class StudioViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("tracknest", Context.MODE_PRIVATE)
    private val store = ProjectStore(File(app.filesDir, "projects"))

    // Every engine call that changes state runs on this one thread, so calls never interleave.
    private val eng = Executors.newSingleThreadExecutor { Thread(it, "tracknest-engine") }.asCoroutineDispatcher()

    var projects by mutableStateOf<List<Project>>(emptyList()); private set
    var project by mutableStateOf<Project?>(null); private set
    /** Per-WAV info (peaks etc.) for every file a clip references; filled off the main thread. */
    var wavs by mutableStateOf<Map<String, WavInfo>>(emptyMap()); private set
    var selectedId by mutableStateOf<String?>(null); private set
    var selectedClipId by mutableStateOf<String?>(null); private set
    var playing by mutableStateOf(false); private set
    var recording by mutableStateOf(false); private set
    var recTrackId by mutableStateOf<String?>(null); private set
    var recFrom by mutableLongStateOf(0L); private set
    /** Read this only in draw/layout lambdas or tiny composables: it changes ~30x/s while the transport runs. */
    var positionFrames by mutableLongStateOf(0L); private set
    var engineRate by mutableIntStateOf(0); private set
    var engineReady by mutableStateOf(false); private set
    var route by mutableStateOf(Route.SPEAKER); private set
    var monitoring by mutableStateOf(false); private set
    var latency by mutableStateOf(LatencyInfo()); private set
    var latencyKnown by mutableStateOf(false); private set
    var status by mutableStateOf(StatusInfo()); private set
    var optimizing by mutableStateOf(false); private set
    var probeFailed by mutableStateOf(false); private set
    var xruns by mutableIntStateOf(0); private set
    var calibrating by mutableStateOf(false); private set
    var exporting by mutableStateOf(false); private set
    var importing by mutableStateOf<Float?>(null); private set
    var micGranted by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null); private set
    var rateWarning by mutableStateOf<String?>(null); private set
    var inputGain by mutableFloatStateOf(prefs.getFloat("input_gain", 1f)); private set
    var inputLevel by mutableFloatStateOf(0f); private set
    var clipping by mutableStateOf(false); private set
    /** Output peaks per track index, refreshed ~30x/s while the transport runs and [levelsWanted]. Read in draw lambdas. */
    var trackLevels by mutableStateOf(FloatArray(0)); private set
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set
    /** Live recording waveform: [liveCount] peaks (one per [PEAK_FRAMES] input frames) in [livePeakBuf]. */
    var liveCount by mutableIntStateOf(0); private set
    var livePeakBuf = FloatArray(1 shl 14); private set

    /** Set by the mixer sheet while it is open so meters are only polled when someone looks at them. */
    @Volatile var levelsWanted = false

    @Volatile private var engineRunning = false
    @Volatile private var resumed = false
    @Volatile private var recFile: File? = null
    @Volatile var scrubbing = false; private set
    @Volatile private var posHoldUntil = 0L
    private var lastIds: Set<Int>? = null
    private var lastRoute: Route? = null
    private var monitorManual = false
    private var saveJob: Job? = null

    private val undoStack = UndoStack<Project>(50)
    private var lastKey: String? = null
    private var lastKeyAt = 0L

    // Serialise engine-buffer registration + clip pushes (syncMutex) and open/close/pause/resume (life).
    private val syncMutex = Mutex()
    private val life = Mutex()
    private val wavLock = Any()

    // Engine buffer registry: wav file -> buffer id. Only touched on the engine thread.
    private val bufIds = HashMap<String, Int>()
    private val freeIds = ArrayDeque<Int>()
    private var nextBuf = 0
    private val peakTmp = FloatArray(512)

    init {
        refreshProjects()
        viewModelScope.launch {
            var tick = 0
            var clipUntil = 0L
            while (true) {
                val active = playing || recording
                delay(if (active) 33 else 66)
                val p = project
                if (!engineRunning || p == null) continue
                tick++
                if (active) {
                    if (!scrubbing && SystemClock.uptimeMillis() >= posHoldUntil) positionFrames = EngineBridge.positionFrames()
                    if (levelsWanted || recording) {
                        val n = minOf(p.tracks.size, MAX_TRACKS)
                        trackLevels = FloatArray(n) { EngineBridge.trackPeak(it) }
                        // Diagnostics: what each earlier layer actually played during the take.
                        if (recording) {
                            if (recPeaks.size != n) recPeaks = FloatArray(n)
                            for (i in 0 until n) recPeaks[i] = maxOf(recPeaks[i], trackLevels[i])
                        }
                    }
                    if (recording) drainLivePeaks()
                    // Stop after the last clip plus a 2 s tail for delay/reverb, unless looping or recording.
                    if (playing && !recording && !p.loopOn && engineRate > 0 && positionFrames > lengthOf(p) + 2L * engineRate) {
                        playing = false
                        viewModelScope.launch(eng) { EngineBridge.pause(); positionFrames = EngineBridge.positionFrames() }
                    }
                } else if (trackLevels.isNotEmpty()) trackLevels = FloatArray(0)

                val peak = EngineBridge.inputPeak()
                inputLevel = if (peak > inputLevel) peak else inputLevel * 0.85f
                val now = System.currentTimeMillis()
                if (peak >= 0.99f) clipUntil = now + 1500
                val clip = now < clipUntil
                if (clip != clipping) clipping = clip

                if (tick % (if (active) 30 else 15) == 0) withContext(eng) {
                    // xrunCount() also drives buffer-size tuning, so poll it ~1x/s while running.
                    if (playing || recording) xruns = EngineBridge.xrunCount()
                    refreshLatencyLocked()
                }
            }
        }
    }

    fun clearMessage() { message = null }
    private fun say(m: String) { message = m }

    // ---- derived helpers ----

    fun selectedTrack(): Track? = project?.let { p -> p.tracks.firstOrNull { it.id == selectedId } }
    private fun indexOf(id: String) = project?.tracks?.indexOfFirst { it.id == id } ?: -1

    fun lengthOf(p: Project): Long = ClipOps.lengthOf(p.tracks)

    fun barFrames(p: Project): Long = engineRate.coerceAtLeast(1) * 60L * p.beatsPerBar / p.bpm.coerceAtLeast(1)

    /** Snap grid for clip edits (one beat), or 0 when snapping is off. */
    fun snapGrid(p: Project): Long = if (p.snapToGrid && engineRate > 0) ClipOps.gridFrames(engineRate, p.bpm) else 0L

    fun minClipLen(): Long = ClipOps.minLen(engineRate.coerceAtLeast(1))

    fun fileFrames(wav: String, fallback: Long): Long = wavs[wav]?.frames ?: fallback

    /** Runs [f] on the engine thread when the engine is up. */
    private fun onEngine(f: () -> Unit) {
        viewModelScope.launch(eng) { if (engineRunning) f() }
    }

    // ---- editing with undo ----

    private fun refreshUndoFlags() { canUndo = undoStack.canUndo; canRedo = undoStack.canRedo }

    /** Pushes [snapshot]; repeated calls with the same [key] within 1.2 s coalesce (slider drags). */
    private fun checkpoint(key: String?, snapshot: Project) {
        val now = SystemClock.uptimeMillis()
        if (key != null && key == lastKey && now - lastKeyAt < 1200) { lastKeyAt = now; return }
        lastKey = key
        lastKeyAt = now
        undoStack.push(snapshot)
        refreshUndoFlags()
    }

    /** Applies [f] to the project as one undoable step. Returns false when nothing changed. */
    private fun edit(key: String? = null, f: (Project) -> Project): Boolean {
        val cur = project ?: return false
        val next = f(cur)
        if (next == cur) return false
        checkpoint(key, cur)
        project = next
        return true
    }

    /** Project-wide setting changes (bpm, loop, offset...) are not part of undo. */
    private fun setting(f: (Project) -> Project) { project = project?.let(f) }

    private fun editTracks(key: String? = null, f: (List<Track>) -> List<Track>): Boolean = edit(key) { p -> p.copy(tracks = f(p.tracks)) }

    private fun editTrack(id: String, key: String? = null, f: (Track) -> Track) =
        editTracks(key) { ts -> ts.map { if (it.id == id) f(it) else it } }

    private fun fixSelection() {
        val p = project ?: return
        if (p.tracks.none { it.id == selectedId }) selectedId = p.tracks.firstOrNull()?.id
        if (selectedClipId != null && ClipOps.find(p.tracks, selectedClipId!!) == null) selectedClipId = null
    }

    fun undo() {
        if (recording) return
        val cur = project ?: return
        val prev = undoStack.undo(cur) ?: return
        restore(prev)
    }

    fun redo() {
        if (recording) return
        val cur = project ?: return
        val next = undoStack.redo(cur) ?: return
        restore(next)
    }

    /** Only the tracks are restored so bpm, loop and similar settings keep their latest values. */
    private fun restore(snap: Project) {
        setting { it.copy(tracks = snap.tracks) }
        lastKey = null
        refreshUndoFlags()
        fixSelection()
        autoMonitor()
        saveNow()
        sync(true)
    }

    private fun persist() {
        val p = project ?: return
        store.save(p.copy(lengthFrames = lengthOf(p)))
    }

    /** Debounced save for slider-style edits. */
    private fun commit() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch(eng) { delay(400); persist() }
    }

    private fun saveNow() {
        saveJob?.cancel()
        viewModelScope.launch(eng) { persist() }
    }

    // ---- wav registry / engine sync ----

    private fun allocId(): Int {
        freeIds.removeFirstOrNull()?.let { return it }
        check(nextBuf < 1024) { "Too many audio files in one session" }
        return nextBuf++
    }

    /** Computes peaks (call off the main thread), loads the samples into the engine and records the info. */
    private suspend fun registerWav(name: String, samples: FloatArray, rate: Int) {
        val info = WavInfo(samples.size.toLong(), rate, peaksPer(samples, PEAK_FRAMES))
        withContext(eng) {
            val id = bufIds.getOrPut(name) { allocId() }
            EngineBridge.loadBuffer(id, samples)
        }
        synchronized(wavLock) { wavs = wavs + (name to info) }
    }

    /** Decodes every WAV the project references and doesn't have a buffer for yet (IO thread). */
    private suspend fun ensureWavs(p: Project) {
        val dir = store.dir(p.id)
        for (n in p.tracks.flatMap { t -> t.clips.map { it.wav } }.toSet()) {
            if (wavs.containsKey(n)) continue
            withContext(Dispatchers.IO) {
                try {
                    val (s, r) = WavIO.readMono(File(dir, n))
                    registerWav(n, s, r)
                } catch (e: Exception) {
                    say("Could not read $n: ${e.message}")
                }
            }
        }
    }

    private fun pushClipsLocked(p: Project) {
        for (i in 0 until minOf(p.tracks.size, MAX_TRACKS)) {
            val cl = p.tracks[i].clips.filter { bufIds.containsKey(it.wav) }.take(MAX_CLIPS_PER_TRACK)
            EngineBridge.setTrackClipFades(
                i, IntArray(cl.size) { ClipOps.fadeFrames(cl[it], cl[it].fadeIn, engineRate) },
                IntArray(cl.size) { ClipOps.fadeFrames(cl[it], cl[it].fadeOut, engineRate) },
            )
            EngineBridge.setTrackClips(
                i, IntArray(cl.size) { bufIds[cl[it].wav]!! }, LongArray(cl.size) { cl[it].start },
                LongArray(cl.size) { cl[it].srcOffset }, LongArray(cl.size) { cl[it].length },
            )
        }
    }

    /** Frees engine buffers no clip of the current project references (undo re-decodes them on demand). */
    private fun gcBuffersLocked(p: Project) {
        val used = p.tracks.flatMapTo(HashSet()) { t -> t.clips.map { it.wav } }
        for ((name, id) in bufIds.entries.toList()) {
            if (name in used) continue
            EngineBridge.freeBuffer(id)
            bufIds.remove(name)
            freeIds.addLast(id)
            synchronized(wavLock) { wavs = wavs - name }
        }
    }

    private fun pushAllLocked(p: Project) {
        val n = minOf(p.tracks.size, MAX_TRACKS)
        if (p.tracks.size > MAX_TRACKS) say("Only the first $MAX_TRACKS tracks are played")
        EngineBridge.setTrackCount(n)
        for (i in 0 until n) {
            val t = p.tracks[i]
            EngineBridge.setTrackGain(i, t.gain)
            EngineBridge.setTrackPan(i, t.pan)
            EngineBridge.setTrackMute(i, t.mute)
            EngineBridge.setTrackSolo(i, t.solo)
            for (k in 0 until FxParam.PARAM_COUNT) EngineBridge.setTrackParam(i, k, t.fx[k])
        }
        pushClipsLocked(p)
        EngineBridge.setInputTrack(selectedIndexForEngine(p))
        pushMetronomeLocked()
        pushTransportLocked()
        updateRateWarning()
    }

    private suspend fun syncNow(all: Boolean) = syncMutex.withLock {
        val p = project ?: return@withLock
        ensureWavs(p)
        withContext(eng) {
            if (engineRunning) { if (all) pushAllLocked(p) else pushClipsLocked(p) }
            gcBuffersLocked(p)
        }
    }

    /** [all] = also resend track count, mixer and Fx state; otherwise only the clip tables (cheap, safe while playing). */
    private fun sync(all: Boolean) { viewModelScope.launch { syncNow(all) } }

    private fun selectedIndexForEngine(p: Project): Int {
        val i = p.tracks.indexOfFirst { it.id == selectedId }
        return if (i in 0 until MAX_TRACKS) i else -1
    }

    private fun updateRateWarning() {
        val p = project ?: return
        val used = p.tracks.flatMapTo(HashSet()) { t -> t.clips.map { it.wav } }
        val bad = used.mapNotNull { wavs[it] }.firstOrNull { it.rate != engineRate }
        rateWarning = if (engineRate > 0) bad?.let {
            "Some audio is ${it.rate} Hz but the engine runs at $engineRate Hz, so it will play at the wrong speed."
        } else null
    }

    // ---- projects ----

    private fun refreshProjects() {
        viewModelScope.launch(Dispatchers.IO) { projects = store.list() }
    }

    fun createProject(name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val p = store.create(name.trim().ifEmpty { "Untitled" })
            projects = store.list()
            withContext(Dispatchers.Main) { openProject(p) }
        }
    }

    /** Writes every project into the zip the user picked (system file picker). */
    fun backupProjects(uri: android.net.Uri) {
        viewModelScope.launch {
            say(withContext(Dispatchers.IO) {
                try {
                    val out = getApplication<Application>().contentResolver.openOutputStream(uri, "wt") ?: throw IllegalStateException("cannot open file")
                    val n = out.use { ProjectBackup.write(File(getApplication<Application>().filesDir, "projects"), it) }
                    "Backed up $n project${if (n == 1) "" else "s"}"
                } catch (e: Exception) { "Backup failed: ${e.message}" }
            })
        }
    }

    /** Adds the projects from a backup zip; projects already on this phone are left untouched. */
    fun restoreProjects(uri: android.net.Uri) {
        viewModelScope.launch {
            say(withContext(Dispatchers.IO) {
                try {
                    val ins = getApplication<Application>().contentResolver.openInputStream(uri) ?: throw IllegalStateException("cannot open file")
                    val n = ins.use { ProjectBackup.restore(it, File(getApplication<Application>().filesDir, "projects")) }
                    projects = store.list()
                    if (n == 0) "Nothing new to restore" else "Restored $n project${if (n == 1) "" else "s"}"
                } catch (e: Exception) { "Restore failed: ${e.message}" }
            })
        }
    }

    fun deleteProject(p: Project) {
        viewModelScope.launch(Dispatchers.IO) {
            store.delete(p.id)
            projects = store.list()
        }
    }

    fun openProject(p: Project) {
        project = p
        synchronized(wavLock) { wavs = emptyMap() }
        undoStack.clear()
        lastKey = null
        refreshUndoFlags()
        selectedId = p.tracks.firstOrNull()?.id
        selectedClipId = null
        positionFrames = 0
        playing = false
        recording = false
        xruns = 0
        monitorManual = false
        viewModelScope.launch {
            life.withLock {
                withContext(Dispatchers.IO) { cleanupOrphans(p) }
                withContext(eng) {
                    bufIds.clear(); freeIds.clear(); nextBuf = 0 // a new project starts with a clean registry
                    if (resumed) startEngineLocked()
                }
                syncNow(true)
                autoMonitor()
            }
        }
    }

    /** Takes that no clip references any more (deleted tracks, undone recordings). Safe at open: undo is empty. */
    private fun cleanupOrphans(p: Project) {
        val used = p.tracks.flatMapTo(HashSet()) { t -> t.clips.map { it.wav } }
        store.dir(p.id).listFiles { f -> f.extension == "wav" }?.forEach { if (it.name !in used) it.delete() }
    }

    fun closeProject() {
        saveJob?.cancel()
        viewModelScope.launch {
            life.withLock {
                finishRecording()
                withContext(eng) {
                    if (project != null) persist()
                    stopEngineLocked()
                    for (id in bufIds.values) EngineBridge.freeBuffer(id)
                    bufIds.clear(); freeIds.clear(); nextBuf = 0
                }
                project = null
                selectedId = null
                selectedClipId = null
                refreshProjects()
            }
        }
    }

    fun renameProject(name: String) {
        setting { it.copy(name = name.trim().ifEmpty { it.name }) }
        saveNow()
    }

    // ---- lifecycle ----

    fun setMic(granted: Boolean) {
        micGranted = granted
        if (granted && resumed && project != null && !engineRunning) {
            viewModelScope.launch { life.withLock { withContext(eng) { startEngineLocked() }; syncNow(true) } }
        }
    }

    fun onResume() {
        resumed = true
        if (project != null) viewModelScope.launch { life.withLock { withContext(eng) { startEngineLocked() }; syncNow(true) } }
    }

    fun onPause() {
        resumed = false
        playing = false
        saveJob?.cancel()
        viewModelScope.launch {
            life.withLock {
                finishRecording() // end the take (stopRecording) before the engine stops
                withContext(eng) {
                    if (project != null) persist()
                    stopEngineLocked()
                }
            }
        }
    }

    override fun onCleared() {
        eng.close()
    }

    // ---- engine (all *Locked functions run on the engine thread) ----

    private fun cfgKey() = "cfg_${route.name}"

    /**
     * First start on a route runs the config probe once (several seconds, off main) and remembers the
     * winner; later starts on that route open the remembered config directly.
     */
    // ---- input source / level ----

    /** Record from the phone's own mic (default) even when earphones with a mic are plugged in. */
    var usePhoneMic by mutableStateOf(prefs.getBoolean("use_phone_mic", true)); private set
    var noiseReduction by mutableStateOf(prefs.getBoolean("noise_reduction", true)); private set
    var autoLeveling by mutableStateOf(false); private set
    private var recPeaks = FloatArray(0)

    private fun pushInputDeviceLocked() {
        val am = getApplication<Application>().getSystemService(AudioManager::class.java)
        val id = if (usePhoneMic) am?.getDevices(AudioManager.GET_DEVICES_INPUTS)
            ?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }?.id ?: 0 else 0
        EngineBridge.setInputDevice(id)
    }

    fun changeUsePhoneMic(on: Boolean) {
        usePhoneMic = on
        prefs.edit().putBoolean("use_phone_mic", on).apply()
        onEngine { pushInputDeviceLocked(); EngineBridge.restart() }
    }

    fun changeNoiseReduction(on: Boolean) {
        noiseReduction = on
        prefs.edit().putBoolean("noise_reduction", on).apply()
        onEngine { EngineBridge.setNoiseReduction(on) }
    }

    /** Listens ~4 s while the user plays, then sets the gain so the loudest note peaks near -9 dBFS. */
    fun autoLevel() {
        if (autoLeveling || !engineRunning || recording) return
        autoLeveling = true
        say("Play your loudest part for 4 seconds…")
        viewModelScope.launch {
            var peak = 0f
            val end = SystemClock.uptimeMillis() + 4000
            while (SystemClock.uptimeMillis() < end) { delay(50); peak = maxOf(peak, inputLevel) }
            autoLeveling = false
            if (peak < 1e-4f) { say("Didn't hear anything — check the mic and try again"); return@launch }
            val g = (inputGain * 0.35f / peak).coerceIn(0.25f, 64f)
            changeInputGain(g)
            say("Input gain set to %+.1f dB".format(20 * kotlin.math.log10(g)))
        }
    }

    private fun startEngineLocked() {
        if (engineRunning) return
        pushInputDeviceLocked()
        val saved = prefs.getInt(cfgKey(), NO_CFG)
        val ok = if (saved != NO_CFG) {
            EngineBridge.setPreferredConfig(saved)
            EngineBridge.start()
        } else if (!micGranted) {
            EngineBridge.setPreferredConfig(AudioConfig.AUTO)
            EngineBridge.start()
        } else probeLocked()
        if (!ok) { say("Audio engine failed to start"); return }
        engineRunning = true
        engineRate = EngineBridge.sampleRate()
        engineReady = true
        applySettingsLocked()
    }

    private fun probeLocked(): Boolean {
        optimizing = true
        probeFailed = false
        try {
            EngineBridge.setPreferredConfig(AudioConfig.AUTO)
            val log = EngineBridge.probeConfigs()
            Log.i("TrackNest", "probe (${route.name}):\n$log")
            val code = EngineBridge.activeConfig()
            if (code >= 0) {
                prefs.edit().putInt(cfgKey(), code).apply()
                return true
            }
            probeFailed = true
            return EngineBridge.start()
        } finally {
            optimizing = false
        }
    }

    private fun stopEngineLocked() {
        if (engineRunning) {
            EngineBridge.pause()
            EngineBridge.stop()
            engineRunning = false
        }
        engineReady = false
        playing = false
        recording = false
    }

    /** Output devices changed: reopen the streams with the config remembered for the new route (or probe it). */
    private fun reopenForRouteLocked() {
        pushInputDeviceLocked()
        val saved = prefs.getInt(cfgKey(), NO_CFG)
        if (saved != NO_CFG || !micGranted) {
            EngineBridge.setPreferredConfig(if (saved != NO_CFG) saved else AudioConfig.AUTO)
            if (!EngineBridge.restart()) say("Audio engine failed to restart")
        } else {
            EngineBridge.stop()
            engineRunning = false
            startEngineLocked()
        }
        engineRate = EngineBridge.sampleRate()
        playing = EngineBridge.isPlaying()
        updateRateWarning()
    }

    /** Forget the remembered config for this route and probe again. */
    fun reoptimize() {
        if (playing || recording) return
        viewModelScope.launch {
            life.withLock {
                withContext(eng) {
                    if (engineRunning) stopEngineLocked()
                    prefs.edit().remove(cfgKey()).apply()
                    startEngineLocked()
                }
                syncNow(true)
            }
        }
    }

    // Per route AND audio config: a loopback measured on the shared path is wrong for the exclusive one.
    private fun calKey() = "cal_${route.name}_${EngineBridge.activeConfig()}"
    private fun reportedKey() = "reported_${route.name}"

    // The S23 measured ~9 ms of converter delay that stream timestamps don't report; it's the same on
    // wired routes, so an uncalibrated non-Bluetooth route borrows the speaker loopback for this config.
    private fun savedCal(): Int {
        val own = prefs.getInt(calKey(), -1)
        if (own > 0 || route == Route.BLUETOOTH) return own
        return prefs.getInt("cal_${Route.SPEAKER.name}_${EngineBridge.activeConfig()}", -1)
    }

    private fun applySettingsLocked() {
        val saved = savedCal()
        EngineBridge.setLatencyOverrideFrames(if (saved > 0) saved else -1)
        EngineBridge.setMonitoring(monitoring)
        EngineBridge.setInputGain(inputGain)
        EngineBridge.setNoiseReduction(noiseReduction)
        pushMetronomeLocked()
        pushTransportLocked()
        refreshLatencyLocked()
    }

    private fun pushMetronomeLocked() {
        val p = project ?: return
        EngineBridge.setMetronome(p.metronomeOn, p.bpm.toFloat(), p.beatsPerBar)
        EngineBridge.setMetronomeVolume(p.clickVolume)
    }

    private fun pushTransportLocked() {
        val p = project ?: return
        EngineBridge.setLoop(p.loopOn && p.loopEnd - p.loopStart >= 2048, p.loopStart, p.loopEnd)
        EngineBridge.setCountIn(p.countInBars)
        EngineBridge.setManualOffsetMs(p.manualOffsetMs)
    }

    private fun refreshLatencyLocked() {
        if (!engineRunning) return
        val rate = engineRate.coerceAtLeast(1)
        val cal = savedCal() > 0
        val known = cal || prefs.getBoolean(reportedKey(), false)
        latency = LatencyInfo(
            EngineBridge.reportedLatencyMs(),
            EngineBridge.roundTripLatencyFrames() * 1000.0 / rate,
            cal,
            known,
        )
        if (latencyKnown != known) latencyKnown = known
        status = StatusInfo(EngineBridge.monitorLatencyMs(), EngineBridge.callbackLoad(), EngineBridge.activeConfig())
    }

    // ---- route / latency / monitoring ----

    fun onOutputDevices(ids: Set<Int>, newRoute: Route) {
        val devicesChanged = lastIds != null && ids != lastIds
        lastIds = ids
        if (newRoute != lastRoute) monitorManual = false // a new route gets its default monitor state
        lastRoute = newRoute
        route = newRoute
        autoMonitor()
        viewModelScope.launch(eng) {
            if (engineRunning) {
                if (devicesChanged) reopenForRouteLocked()
                applySettingsLocked()
            }
        }
    }

    /** Default: monitor on wired routes when the target track is guitar/bass; off on speaker and Bluetooth. */
    private fun autoMonitor() {
        if (monitorManual) return
        val t = selectedTrack()
        val want = route == Route.WIRED && (t?.type == TrackType.GUITAR || t?.type == TrackType.BASS)
        if (want != monitoring) {
            monitoring = want
            onEngine { EngineBridge.setMonitoring(want) }
        }
    }

    fun setMonitor(on: Boolean) {
        monitorManual = true
        monitoring = on
        onEngine { EngineBridge.setMonitoring(on) }
    }

    fun changeInputGain(g: Float) {
        inputGain = g.coerceIn(0f, 64f)
        prefs.edit().putFloat("input_gain", inputGain).apply()
        val v = inputGain
        onEngine { EngineBridge.setInputGain(v) }
    }

    fun setManualOffset(ms: Float) {
        val v = ms.coerceIn(-50f, 50f)
        setting { it.copy(manualOffsetMs = v) }
        onEngine { EngineBridge.setManualOffsetMs(v) }
        commit()
    }

    fun calibrate() {
        if (calibrating || playing || recording || !engineRunning) return
        calibrating = true
        viewModelScope.launch(eng) {
            try {
                val frames = EngineBridge.calibrate() // blocking; runs on the engine thread, never main
                if (frames > 0) {
                    prefs.edit().putInt(calKey(), frames).remove(reportedKey()).apply()
                    EngineBridge.setLatencyOverrideFrames(frames)
                    say("Calibrated: %.1f ms".format(frames * 1000.0 / engineRate.coerceAtLeast(1)))
                } else {
                    say("Calibration failed. Check the instructions and try again.")
                }
                refreshLatencyLocked()
            } finally {
                calibrating = false
            }
        }
    }

    /** For guitar-adapter users who cannot calibrate: trust the device's reported latency (override -1). */
    fun useReportedLatency() {
        prefs.edit().remove(calKey()).putBoolean(reportedKey(), true).apply()
        viewModelScope.launch(eng) {
            if (engineRunning) EngineBridge.setLatencyOverrideFrames(-1)
            refreshLatencyLocked()
        }
    }

    // ---- tuner ----

    fun setTuner(on: Boolean) = onEngine { EngineBridge.setTuner(on) }

    /** YIN runs on the calling thread, so keep it off main and off the engine thread. */
    suspend fun readTunerHz(): Float = withContext(Dispatchers.Default) { EngineBridge.tunerHz() }

    // ---- transport ----

    /** The poll loop must not overwrite a position the UI just set before the engine has applied it. */
    private fun holdPoll() { posHoldUntil = SystemClock.uptimeMillis() + 120 }

    fun togglePlay() {
        if (recording || !engineRunning) return
        if (playing) {
            playing = false
            viewModelScope.launch(eng) {
                EngineBridge.pause()
                positionFrames = EngineBridge.positionFrames()
            }
        } else {
            val from = positionFrames
            playing = true
            holdPoll()
            viewModelScope.launch(eng) { EngineBridge.play(from) }
        }
    }

    fun seek(frames: Long) {
        if (recording) return
        val to = frames.coerceAtLeast(0)
        positionFrames = to
        holdPoll()
        if (engineRunning) viewModelScope.launch(eng) { EngineBridge.seek(to) }
    }

    private var lastScrubAt = 0L
    private var pendingScrub = -1L

    /** Ruler drag: moves the playhead immediately and sends engine seeks at most ~30x/s. */
    fun scrub(frames: Long) {
        if (recording) return
        scrubbing = true
        val to = frames.coerceAtLeast(0)
        positionFrames = to
        val now = SystemClock.uptimeMillis()
        if (now - lastScrubAt >= 33) {
            lastScrubAt = now
            pendingScrub = -1
            if (engineRunning) viewModelScope.launch(eng) { EngineBridge.seek(to) }
        } else pendingScrub = to
    }

    fun scrubEnd() {
        val last = pendingScrub
        pendingScrub = -1
        scrubbing = false
        holdPoll()
        if (last >= 0 && engineRunning) viewModelScope.launch(eng) { EngineBridge.seek(last) }
    }

    fun returnToStart() = seek(0)

    /** One bar forward, or back to the start of this bar (previous bar if already near its start). */
    fun skipBar(dir: Int) {
        val p = project ?: return
        val bar = barFrames(p).coerceAtLeast(1)
        val pos = positionFrames
        val b = pos / bar
        val target = when {
            dir > 0 -> (b + 1) * bar
            pos > b * bar + engineRate / 5 -> b * bar
            else -> ((b - 1) * bar).coerceAtLeast(0)
        }
        seek(target)
    }

    fun toggleLoop() {
        val p = project ?: return
        if (!p.loopOn && p.loopEnd - p.loopStart < 2048) {
            val bar = barFrames(p).coerceAtLeast(1)
            val s = positionFrames / bar * bar
            setting { it.copy(loopOn = true, loopStart = s, loopEnd = s + 4 * bar) }
        } else setting { it.copy(loopOn = !it.loopOn) }
        onEngine { pushTransportLocked() }
        commit()
    }

    fun setLoopRegion(start: Long, end: Long) {
        val s = start.coerceAtLeast(0)
        val e = maxOf(end, s + 2048)
        setting { it.copy(loopStart = s, loopEnd = e) }
        onEngine { pushTransportLocked() }
        commit()
    }

    fun cycleCountIn() {
        setting { it.copy(countInBars = (it.countInBars + 1) % 3) }
        onEngine { pushTransportLocked() }
        commit()
    }

    fun toggleSnap() { setting { it.copy(snapToGrid = !it.snapToGrid) }; commit() }

    // ---- recording ----

    private fun drainLivePeaks() {
        while (true) {
            val n = EngineBridge.livePeaks(peakTmp)
            if (n <= 0) break
            val c = liveCount
            if (c + n > livePeakBuf.size) livePeakBuf = livePeakBuf.copyOf(maxOf(livePeakBuf.size * 2, c + n))
            System.arraycopy(peakTmp, 0, livePeakBuf, c, n)
            liveCount = c + n
            if (n < peakTmp.size) break
        }
    }

    fun toggleRecord() {
        if (recording) {
            viewModelScope.launch { finishRecording() }
            return
        }
        if (!micGranted) { say("Microphone permission is needed to record"); return }
        if (!engineRunning || calibrating || project == null) return
        viewModelScope.launch {
            // Layering: record into the selected track only while it is empty. If it already holds a
            // take, record a NEW layer below it (same instrument + Fx) so every earlier layer keeps
            // playing while you record, instead of being muted and overwritten.
            val sel = selectedTrack()
            val t = sel?.takeIf { it.clips.isEmpty() } ?: run {
                val cur = project ?: return@launch
                if (cur.tracks.size >= MAX_TRACKS) { say("Track limit ($MAX_TRACKS) reached"); return@launch }
                val base = newTrack(cur, sel?.type ?: TrackType.VOICE, emptyList())
                val nt = if (sel == null) base else base.copy(fx = sel.fx, fxPreset = sel.fxPreset, gain = sel.gain, pan = sel.pan)
                val at = cur.tracks.indexOfFirst { it.id == sel?.id }
                edit { pr ->
                    val l = pr.tracks.toMutableList()
                    if (at >= 0) l.add(at + 1, nt) else l.add(nt)
                    pr.copy(tracks = l)
                }
                selectedId = nt.id
                autoMonitor()
                saveNow()
                syncNow(true)
                nt
            }
            val p = project ?: return@launch
            val ti = p.tracks.indexOfFirst { it.id == t.id }
            if (ti !in 0 until MAX_TRACKS) { say("Only the first $MAX_TRACKS tracks can be recorded"); return@launch }
            val file = File(store.dir(p.id), "take_${System.currentTimeMillis()}.wav")
            val wasPlaying = playing
            val from = positionFrames
            recFile = file
            recTrackId = t.id
            recFrom = from
            liveCount = 0
            selectedClipId = null
            recording = true
            playing = true
            holdPoll()
            val ok = withContext(eng) {
                // Recording starts the transport from the engine's current position, so line it up first.
                if (!wasPlaying) EngineBridge.seek(from)
                while (EngineBridge.livePeaks(peakTmp) > 0) { /* drop stale peaks */ }
                EngineBridge.setLoop(false, 0, 0) // no wrapping while a take is running
                EngineBridge.setCountIn(p.countInBars)
                EngineBridge.setTrackMute(ti, true) // the track stays silent during its own take
                EngineBridge.startRecording(file.absolutePath)
            }
            if (!ok) {
                recFile = null
                recTrackId = null
                recording = false
                playing = false
                withContext(eng) { restoreAfterTakeLocked(ti) }
                say("Could not start recording")
            }
        }
    }

    private fun restoreAfterTakeLocked(ti: Int) {
        val p = project ?: return
        p.tracks.getOrNull(ti)?.let { EngineBridge.setTrackMute(ti, it.mute) }
        pushTransportLocked()
    }

    /** Stops the take, then decodes it off the main thread and adds it as a new clip on the armed track. */
    private suspend fun finishRecording() {
        val f = recFile ?: return
        recFile = null
        val tid = recTrackId
        val ti = project?.tracks?.indexOfFirst { it.id == tid } ?: -1
        project?.let { p ->
            Log.i("TrackNest", "take mix: " + p.tracks.take(MAX_TRACKS).mapIndexed { i, t ->
                "%s[mute=%b solo=%b gain=%.2f clips=%d peak=%.3f]".format(t.name, t.mute, t.solo, t.gain, t.clips.size, recPeaks.getOrElse(i) { -1f })
            }.joinToString(" "))
        }
        recPeaks = FloatArray(0)
        val (start, comp) = withContext(eng) {
            val s = EngineBridge.stopRecording()
            EngineBridge.pause()
            positionFrames = EngineBridge.positionFrames()
            restoreAfterTakeLocked(ti)
            s to EngineBridge.lastTakeCompensationFrames()
        }
        playing = false
        try {
            val p = project ?: throw IllegalStateException("project closed")
            if (start < 0 || !f.isFile) throw IllegalStateException("engine reported failure")
            if (p.tracks.none { it.id == tid }) throw IllegalStateException("track was removed")
            val (s, r) = withContext(Dispatchers.IO) { WavIO.readMono(f) }
            if (s.isEmpty()) throw IllegalStateException("nothing was recorded")
            // A quiet take (phone mic, no AGC) is raised in the audio itself, so amp sims get a proper
            // level and the layer fader stays at 0 dB (boosting the fader instead distorted the mix).
            val boost = quietBoost(s.maxOf { kotlin.math.abs(it) })
            if (boost > 1f) withContext(Dispatchers.IO) { scaleWav(f, s, r, boost) }
            val clip = Clip(newId(), f.name, start, 0, s.size.toLong())
            syncMutex.withLock {
                withContext(Dispatchers.IO) { registerWav(f.name, s, r) }
                val firstAudio = p.tracks.none { it.clips.isNotEmpty() }
                edit { q ->
                    q.copy(
                        tracks = q.tracks.map { if (it.id == tid) it.copy(clips = ClipOps.overwrite(it.clips, clip)) else it },
                        sampleRate = if (firstAudio) r else q.sampleRate,
                    )
                }
            }
            selectedClipId = clip.id
            saveNow()
            syncNow(false)
            if (boost > 1f) say("Quiet take raised %+.0f dB".format(20 * kotlin.math.log10(boost)))
            else say("Take placed with %.1f ms compensation".format(comp * 1000.0 / r))
        } catch (e: Exception) {
            f.delete()
            say("Recording failed: ${e.message}")
        } finally {
            recording = false
            recTrackId = null
        }
    }

    // ---- tracks ----

    fun selectTrack(id: String) {
        if (id == selectedId) return
        selectedId = id
        selectedClipId?.let { c -> if (project?.tracks?.firstOrNull { it.id == id }?.clips?.none { it.id == c } != false) selectedClipId = null }
        autoMonitor()
        val i = indexOf(id)
        onEngine { EngineBridge.setInputTrack(if (i in 0 until MAX_TRACKS) i else -1) }
    }

    fun addTrack(type: TrackType) {
        val p = project ?: return
        if (recording) return
        if (p.tracks.size >= MAX_TRACKS) { say("Track limit ($MAX_TRACKS) reached"); return }
        val t = newTrack(p, type, emptyList())
        edit { it.copy(tracks = it.tracks + t) }
        selectedId = t.id
        selectedClipId = null
        autoMonitor()
        saveNow()
        sync(true)
    }

    private fun newId() = UUID.randomUUID().toString()

    private fun newTrack(p: Project, type: TrackType, clips: List<Clip>, name: String? = null): Track {
        val label = typeLabel(type)
        val preset = Presets.defaultFor(type)
        // Next palette colour that is least used so far.
        val color = (0 until PALETTE_SIZE).minByOrNull { c -> p.tracks.count { it.color == c } } ?: 0
        return Track(
            newId(), name ?: "$label ${p.tracks.count { it.type == type } + 1}", clips,
            type = type, color = color, fx = Presets.apply(type, preset), fxPreset = preset?.name ?: "",
        )
    }

    fun renameTrack(id: String, name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        editTrack(id) { it.copy(name = n) }
        commit()
    }

    fun duplicateTrack(id: String) {
        val p = project ?: return
        if (recording) return
        if (p.tracks.size >= MAX_TRACKS) { say("Track limit ($MAX_TRACKS) reached"); return }
        val i = indexOf(id)
        if (i < 0) return
        val src = p.tracks[i]
        // Settings only: the copy is an empty lane.
        val copy = src.copy(id = newId(), name = src.name + " copy", clips = emptyList(), fx = src.fx.copyOf())
        edit { it.copy(tracks = it.tracks.toMutableList().also { l -> l.add(i + 1, copy) }) }
        selectedId = copy.id
        selectedClipId = null
        autoMonitor()
        saveNow()
        sync(true)
    }

    fun deleteTrack(id: String) {
        if (recording) return
        if (!editTracks { ts -> ts.filter { it.id != id } }) return
        fixSelection()
        autoMonitor()
        saveNow()
        sync(true)
    }

    fun clearAudio(id: String) {
        if (recording) return
        if (!editTrack(id) { it.copy(clips = emptyList()) }) return
        fixSelection()
        saveNow()
        sync(false)
    }

    /** Gain that brings a take peaking at [peak] up to ~-6 dBFS; 1 when it is already loud enough. Max +24 dB. */
    fun quietBoost(peak: Float): Float =
        if (peak <= 1e-4f || peak >= 0.25f) 1f else (0.5f / peak).coerceAtMost(16f)

    /** Multiplies the samples in place and rewrites the take as float WAV (IO thread). */
    private fun scaleWav(f: File, s: FloatArray, rate: Int, g: Float) {
        for (i in s.indices) s[i] *= g
        f.outputStream().buffered().use { WavIO.writeFloatMono(it, s, rate) }
    }

    /**
     * Fixes layers recorded too quietly: raises the audio of every quiet take to ~-6 dBFS and puts
     * faders that an older build pushed up for a quiet take back to 0 dB.
     */
    fun boostQuietLayers() {
        val p = project ?: return
        if (recording) return
        viewModelScope.launch {
            val dir = store.dir(p.id)
            var n = 0
            syncMutex.withLock {
                for (name in p.tracks.flatMap { t -> t.clips.map { it.wav } }.toSet()) {
                    val pk = wavs[name]?.peaks?.maxOrNull() ?: continue
                    val b = quietBoost(pk)
                    if (b <= 1f) continue
                    try {
                        withContext(Dispatchers.IO) {
                            val f = File(dir, name)
                            val (s, r) = WavIO.readMono(f)
                            scaleWav(f, s, r, b)
                            registerWav(name, s, r)
                        }
                        n++
                    } catch (e: Exception) { say("Could not fix $name: ${e.message}") }
                }
            }
            if (n > 0) for (t in p.tracks) if (t.gain > 1.5f) setGain(t.id, 1f)
            syncNow(false)
            say(if (n == 0) "No quiet layers found" else "Raised $n quiet take(s); layer volumes reset to 0 dB")
        }
    }

    fun setGain(id: String, g: Float) {
        editTrack(id, "gain:$id") { it.copy(gain = g) }
        val i = indexOf(id)
        if (i in 0 until MAX_TRACKS) onEngine { EngineBridge.setTrackGain(i, g) }
        commit()
    }

    fun setPan(id: String, pan: Float) {
        editTrack(id, "pan:$id") { it.copy(pan = pan) }
        val i = indexOf(id)
        if (i in 0 until MAX_TRACKS) onEngine { EngineBridge.setTrackPan(i, pan) }
        commit()
    }

    fun setMute(id: String, m: Boolean) {
        editTrack(id) { it.copy(mute = m) }
        val i = indexOf(id)
        if (i in 0 until MAX_TRACKS) onEngine { EngineBridge.setTrackMute(i, m) }
        commit()
    }

    fun setSolo(id: String, s: Boolean) {
        editTrack(id) { it.copy(solo = s) }
        val i = indexOf(id)
        if (i in 0 until MAX_TRACKS) onEngine { EngineBridge.setTrackSolo(i, s) }
        commit()
    }

    // ---- clips ----

    private fun clipEdit(f: (List<Track>) -> List<Track>): Boolean {
        val changed = edit { p ->
            val nt = f(p.tracks)
            if (nt.any { it.clips.size > MAX_CLIPS_PER_TRACK }) { say("A track can hold $MAX_CLIPS_PER_TRACK clips"); p } else p.copy(tracks = nt)
        }
        if (changed) { saveNow(); sync(false) }
        return changed
    }

    private fun selectedClip(): Pair<Int, Clip>? = project?.let { p -> selectedClipId?.let { ClipOps.find(p.tracks, it) } }

    fun selectClip(clipId: String?) {
        selectedClipId = clipId
        if (clipId == null) return
        val p = project ?: return
        ClipOps.find(p.tracks, clipId)?.let { (ti, _) -> selectTrack(p.tracks[ti].id) }
    }

    fun deleteSelectedClip() {
        val id = selectedClipId ?: return
        clipEdit { ts -> ts.map { t -> if (t.clips.any { it.id == id }) t.copy(clips = ClipOps.delete(t.clips, id)) else t } }
        selectedClipId = null
    }

    fun duplicateSelectedClip() {
        val (ti, c) = selectedClip() ?: return
        val d = ClipOps.duplicate(c, newId())
        if (clipEdit { ts -> ts.mapIndexed { i, t -> if (i == ti) t.copy(clips = (t.clips + d).sortedBy { it.start }) else t } }) selectedClipId = d.id
    }

    /** Adds [times] - 1 copies after the clip so it plays [times] times in a row. */
    fun repeatSelectedClip(times: Int) {
        val (ti, c) = selectedClip() ?: return
        val copies = ClipOps.repeat(c, times - 1) { newId() }
        clipEdit { ts -> ts.mapIndexed { i, t -> if (i == ti) t.copy(clips = (t.clips + copies).sortedBy { it.start }) else t } }
    }

    fun splitSelectedClip() {
        val (ti, c) = selectedClip() ?: return
        val (l, r) = ClipOps.split(c, positionFrames, minClipLen(), newId()) ?: run { say("Move the playhead inside the clip to split it"); return }
        if (clipEdit { ts -> ts.mapIndexed { i, t -> if (i == ti) t.copy(clips = (t.clips.filter { it.id != c.id } + l + r).sortedBy { it.start }) else t } }) selectedClipId = r.id
    }

    fun toggleFadesSelectedClip() {
        val id = selectedClipId ?: return
        clipEdit { ts -> ClipOps.update(ts, id) { ClipOps.toggleFades(it) } }
    }

    /** Commits a finished drag (move or trim) as one undo step. */
    fun applyClipEdit(clipId: String, track: Int, start: Long, srcOffset: Long, length: Long) {
        val p = project ?: return
        val (ti, c) = ClipOps.find(p.tracks, clipId) ?: return
        val nc = c.copy(start = start, srcOffset = srcOffset, length = length)
        if (nc == c && ti == track) return
        clipEdit { ts -> ClipOps.place(ts, nc, track) }
        if (track != ti) project?.tracks?.getOrNull(track)?.let { selectTrack(it.id) }
    }

    // ---- fx ----

    /** A manual tweak leaves the preset (name cleared) except the blend; one undo step per slider drag (key per param). */
    fun setFx(id: String, param: Int, value: Float) {
        val v = value.coerceIn(Fx.RANGES[param].start, Fx.RANGES[param].endInclusive)
        editTrack(id, "fx:$id:$param") { it.copy(fx = it.fx.copyOf().also { a -> a[param] = v }, fxPreset = if (param == FxParam.BLEND) it.fxPreset else "") }
        val i = indexOf(id)
        if (i in 0 until MAX_TRACKS) onEngine { EngineBridge.setTrackParam(i, param, v) }
        commit()
    }

    fun applyPreset(id: String, preset: FxPreset) {
        val t = project?.tracks?.firstOrNull { it.id == id } ?: return
        val fx = Presets.apply(t.type, preset)
        editTrack(id) { it.copy(fx = fx, fxPreset = preset.name) }
        val i = indexOf(id)
        if (i in 0 until MAX_TRACKS) onEngine { for (k in fx.indices) EngineBridge.setTrackParam(i, k, fx[k]) }
        commit()
    }

    // ---- metronome ----

    private fun metronomeChanged() {
        onEngine { pushMetronomeLocked() }
        commit()
    }

    fun setMetronome(on: Boolean) { setting { it.copy(metronomeOn = on) }; metronomeChanged() }
    fun setBpm(bpm: Int) { setting { it.copy(bpm = bpm.coerceIn(40, 240)) }; metronomeChanged() }
    fun setBeatsPerBar(n: Int) { setting { it.copy(beatsPerBar = n.coerceIn(1, 12)) }; metronomeChanged() }
    fun setClickVolume(v: Float) { setting { it.copy(clickVolume = v.coerceIn(0f, 1f)) }; metronomeChanged() }

    // ---- import ----

    fun importAudio(uri: Uri) {
        val p = project ?: return
        if (importing != null || recording) return
        if (p.tracks.size >= MAX_TRACKS) { say("Track limit ($MAX_TRACKS) reached"); return }
        importing = 0f
        val ctx = getApplication<Application>()
        val at = positionFrames
        viewModelScope.launch(Dispatchers.IO) {
            val file = File(store.dir(p.id), "import_${System.currentTimeMillis()}.wav")
            try {
                val rate = if (engineRate > 0) engineRate else p.sampleRate
                val d = AudioImport.decode(ctx, uri) { importing = it * 0.85f }
                val s = resampleLinear(d.samples, d.rate, rate)
                importing = 0.9f
                file.outputStream().buffered().use { WavIO.writeFloatMono(it, s, rate) }
                val name = displayName(ctx, uri)
                syncMutex.withLock {
                    registerWav(file.name, s, rate)
                    withContext(Dispatchers.Main) {
                        val cur = project ?: return@withContext
                        val t = newTrack(cur, TrackType.AUDIO_IMPORT, listOf(Clip(newId(), file.name, at, 0, s.size.toLong())), name)
                        edit { it.copy(tracks = it.tracks + t) }
                        selectedId = t.id
                        selectedClipId = t.clips.first().id
                        autoMonitor()
                    }
                }
                saveNow()
                syncNow(true)
            } catch (e: Exception) {
                file.delete()
                say("Import failed: ${e.message}")
            } finally {
                importing = null
            }
        }
    }

    private fun displayName(ctx: Context, uri: Uri): String? = try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.substringBeforeLast('.')?.take(24)?.ifBlank { null } else null
        }
    } catch (e: Exception) { null }

    // ---- export ----

    fun export(mp4: Boolean = false) {
        val p = project ?: return
        if (exporting || recording) return
        val rate = engineRate
        val end = lengthOf(p)
        if (end <= 0 || rate <= 0) { say("Nothing to export"); return }
        exporting = true
        saveJob?.cancel()
        viewModelScope.launch {
            val cache = File(getApplication<Application>().cacheDir, "export_${System.currentTimeMillis()}.wav")
            val enc = File(cache.path.removeSuffix(".wav") + ".mp4")
            try {
                if (!engineRunning) throw IllegalStateException("audio engine is not running")
                if (playing) { playing = false; withContext(eng) { EngineBridge.pause() } }
                syncNow(true) // render exactly what is on screen
                // Blocking offline render of every clip with its FX, pan, gain, mute and solo; 2 s of tail.
                val ok = withContext(eng) { EngineBridge.renderMix(cache.absolutePath, end + 2L * rate) }
                if (!ok) throw IllegalStateException("render failed")
                say(withContext(Dispatchers.IO) {
                    if (mp4) {
                        Mp4Export.encode(cache, enc, p.name)
                        saveExport(p.name, enc, "mp4", "video/mp4", MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "Movies/TrackNest", Environment.DIRECTORY_MOVIES)
                    } else saveExport(p.name, cache, "wav", "audio/wav", MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, "Music/TrackNest", Environment.DIRECTORY_MUSIC)
                })
            } catch (e: Exception) {
                say("Export failed: ${e.message}")
            } finally {
                cache.delete()
                enc.delete()
                exporting = false
            }
        }
    }

    private fun saveExport(projectName: String, src: File, ext: String, mime: String, collection: android.net.Uri, relPath: String, legacyDir: String): String {
        val ctx = getApplication<Application>()
        val fileName = projectName.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "project" } + ".$ext"
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
                put(MediaStore.MediaColumns.DATE_TAKEN, System.currentTimeMillis()) // sorts it to the top of Gallery
            }
            val resolver = ctx.contentResolver
            val uri = resolver.insert(collection, values)
                ?: throw IllegalStateException("MediaStore refused the file")
            try {
                resolver.openOutputStream(uri)!!.use { o -> src.inputStream().use { it.copyTo(o) } }
                values.clear()
                values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            return if (ext == "mp4") "Saved on this phone: Gallery > Videos ($relPath/$fileName)"
            else "Saved on this phone: My Files > $relPath/$fileName"
        }
        // API 26-28: no scoped storage insert, so write to the app's own music folder and say where.
        val dir = ctx.getExternalFilesDir(legacyDir) ?: throw IllegalStateException("No storage")
        dir.mkdirs()
        val f = File(dir, fileName)
        src.copyTo(f, overwrite = true)
        return "Exported to ${f.absolutePath}"
    }
}
