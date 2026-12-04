package com.tracknest.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

enum class TrackType { VOICE, GUITAR, BASS, AUDIO_IMPORT }

const val PALETTE_SIZE = 8

/** A slice of a WAV file placed on the timeline: plays [wav] frames [srcOffset, srcOffset+length) at [start]. */
data class Clip(
    val id: String,
    val wav: String,
    val start: Long,
    val srcOffset: Long,
    val length: Long,
    val fadeIn: Boolean = false,
    val fadeOut: Boolean = false,
) {
    val end: Long get() = start + length
}

/** [clips] are kept sorted by start. [fx] is never mutated in place; copy it to change. */
data class Track(
    val id: String,
    val name: String,
    val clips: List<Clip> = emptyList(),
    val gain: Float = 1f,
    val mute: Boolean = false,
    val solo: Boolean = false,
    val type: TrackType = TrackType.VOICE,
    val color: Int = 0,
    val pan: Float = 0f,
    val fx: FloatArray = Fx.defaults(type),
    val fxPreset: String = "",
) {
    // Arrays compare by reference in data classes, so compare fx by content.
    override fun equals(other: Any?) = other is Track && id == other.id && name == other.name &&
        clips == other.clips && gain == other.gain &&
        mute == other.mute && solo == other.solo && type == other.type && color == other.color &&
        pan == other.pan && fx.contentEquals(other.fx) && fxPreset == other.fxPreset

    override fun hashCode() = id.hashCode()
}

data class Project(
    val id: String,
    val name: String,
    val sampleRate: Int,
    val tracks: List<Track>,
    val createdAt: Long,
    val bpm: Int = 100,
    val beatsPerBar: Int = 4,
    val metronomeOn: Boolean = false,
    val clickVolume: Float = 0.6f,
    /** Longest clip end, cached so the project list can show a duration without decoding audio. */
    val lengthFrames: Long = 0,
    val loopOn: Boolean = false,
    val loopStart: Long = 0,
    val loopEnd: Long = 0,
    /** Metronome count-in bars before a take: 0, 1 or 2. */
    val countInBars: Int = 0,
    /** User nudge for take alignment, ms (+ = earlier). */
    val manualOffsetMs: Float = 0f,
    val snapToGrid: Boolean = true,
)

/** Stores each project as root/<id>/project.json; its WAV files live in the same folder. */
class ProjectStore(private val root: File) {
    fun dir(id: String) = File(root, id)

    fun create(name: String, sampleRate: Int = 48000, now: Long = System.currentTimeMillis()): Project =
        Project(UUID.randomUUID().toString(), name, sampleRate, emptyList(), now).also { save(it) }

    fun save(p: Project) {
        val d = dir(p.id).also { it.mkdirs() }
        val tracks = JSONArray()
        for (t in p.tracks) {
            val clips = JSONArray()
            for (c in t.clips) {
                clips.put(
                    JSONObject().put("id", c.id).put("wav", c.wav).put("start", c.start).put("off", c.srcOffset)
                        .put("len", c.length).put("fi", c.fadeIn).put("fo", c.fadeOut)
                )
            }
            tracks.put(
                JSONObject().put("id", t.id).put("name", t.name).put("clips", clips)
                    .put("gain", t.gain.toDouble()).put("mute", t.mute).put("solo", t.solo)
                    .put("type", t.type.name).put("color", t.color).put("pan", t.pan.toDouble())
                    .put("fxPreset", t.fxPreset)
                    .put("fx", JSONArray().also { a -> t.fx.forEach { a.put(it.toDouble()) } })
            )
        }
        val json = JSONObject().put("id", p.id).put("name", p.name).put("sampleRate", p.sampleRate)
            .put("createdAt", p.createdAt).put("tracks", tracks)
            .put("bpm", p.bpm).put("beatsPerBar", p.beatsPerBar).put("metronomeOn", p.metronomeOn)
            .put("clickVolume", p.clickVolume.toDouble()).put("lengthFrames", p.lengthFrames)
            .put("loopOn", p.loopOn).put("loopStart", p.loopStart).put("loopEnd", p.loopEnd)
            .put("countInBars", p.countInBars).put("manualOffsetMs", p.manualOffsetMs.toDouble())
            .put("snap", p.snapToGrid)
        // Write then rename so a crash never leaves a half-written project.json.
        val tmp = File(d, "project.json.tmp")
        tmp.writeText(json.toString())
        Files.move(tmp.toPath(), File(d, "project.json").toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    /**
     * Missing keys fall back to defaults so projects written by older versions still open. The old
     * one-wav-per-track format becomes a single clip whose length is read from the WAV header; the
     * migrated project is saved straight away so that is only done once.
     */
    fun load(id: String): Project? = try {
        val f = File(dir(id), "project.json")
        if (!f.isFile) null else {
            val j = JSONObject(f.readText())
            val ta = j.getJSONArray("tracks")
            var migrated = false
            val p = Project(
                j.getString("id"), j.getString("name"), j.getInt("sampleRate"),
                List(ta.length()) { i -> loadTrack(id, ta.getJSONObject(i), i) { migrated = true } },
                j.getLong("createdAt"),
                j.optInt("bpm", 100), j.optInt("beatsPerBar", 4), j.optBoolean("metronomeOn", false),
                j.optDouble("clickVolume", 0.6).toFloat(), j.optLong("lengthFrames", 0),
                j.optBoolean("loopOn", false), j.optLong("loopStart", 0), j.optLong("loopEnd", 0),
                j.optInt("countInBars", 0).coerceIn(0, 2), j.optDouble("manualOffsetMs", 0.0).toFloat(),
                j.optBoolean("snap", true),
            ).let { if (migrated) it.copy(lengthFrames = ClipOps.lengthOf(it.tracks)) else it }
            if (migrated) save(p)
            p
        }
    } catch (e: Exception) {
        null // corrupt project: skip it rather than crash the list
    }

    private fun loadTrack(projectId: String, t: JSONObject, index: Int, onMigrate: () -> Unit): Track {
        val type = try { TrackType.valueOf(t.optString("type", "VOICE")) } catch (e: IllegalArgumentException) { TrackType.VOICE }
        val fx = Fx.defaults(type)
        t.optJSONArray("fx")?.let { a -> for (k in 0 until minOf(a.length(), fx.size)) fx[k] = a.getDouble(k).toFloat() }
        val clips = ArrayList<Clip>()
        val ca = t.optJSONArray("clips")
        if (ca != null) {
            for (k in 0 until ca.length()) {
                val c = ca.getJSONObject(k)
                clips += Clip(
                    c.getString("id"), c.getString("wav"), c.getLong("start"), c.optLong("off", 0), c.getLong("len"),
                    c.optBoolean("fi", false), c.optBoolean("fo", false),
                )
            }
        } else if (t.has("wav") && !t.isNull("wav") && t.getString("wav").isNotEmpty()) {
            onMigrate()
            val wav = t.getString("wav")
            val len = WavIO.frameCount(File(dir(projectId), wav))
            if (len > 0) clips += Clip(UUID.randomUUID().toString(), wav, t.getLong("start"), 0, len)
        }
        return Track(
            t.getString("id"), t.getString("name"), clips.sortedBy { it.start },
            t.optDouble("gain", 1.0).toFloat(), t.optBoolean("mute", false), t.optBoolean("solo", false),
            type, t.optInt("color", index % PALETTE_SIZE), t.optDouble("pan", 0.0).toFloat(), fx, t.optString("fxPreset", ""),
        )
    }

    fun list(): List<Project> =
        (root.listFiles { f -> f.isDirectory } ?: emptyArray()).mapNotNull { load(it.name) }
            .sortedByDescending { it.createdAt }

    fun delete(id: String) {
        dir(id).deleteRecursively()
    }
}
