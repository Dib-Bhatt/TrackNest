package com.tracknest.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProjectStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun clip(id: String, wav: String, start: Long, len: Long, off: Long = 0, fi: Boolean = false, fo: Boolean = false) =
        Clip(id, wav, start, off, len, fi, fo)

    @Test fun saveLoadListDelete() {
        val store = ProjectStore(tmp.newFolder("projects"))
        val older = store.create("Old", now = 1000)
        val p = store.create("Song", 44100, now = 2000).let {
            it.copy(tracks = listOf(
                Track("t1", "Take 1", listOf(clip("c1", "take_1.wav", 12345L, 500)), 0.75f, mute = true, solo = false),
                Track("t2", "Take 2", listOf(clip("c2", "take_2.wav", 0L, 900)), 1.5f, mute = false, solo = true),
            ))
        }
        store.save(p)

        assertEquals(p, store.load(p.id))
        assertEquals(listOf(p.id, older.id), store.list().map { it.id }) // newest first

        store.delete(p.id)
        assertNull(store.load(p.id))
        assertFalse(store.dir(p.id).exists())
        assertEquals(listOf(older.id), store.list().map { it.id })
    }

    @Test fun newFieldsRoundTrip() {
        val store = ProjectStore(tmp.newFolder("projects"))
        val fx = Presets.apply(TrackType.GUITAR, Presets.guitar[2]).also { it[FxParam.DELAY_MS] = 411f }
        val p = store.create("Jam", now = 5).copy(
            bpm = 128, beatsPerBar = 3, metronomeOn = true, clickVolume = 0.25f, lengthFrames = 96000,
            loopOn = true, loopStart = 4800, loopEnd = 96000, countInBars = 2, manualOffsetMs = -12.5f, snapToGrid = false,
            tracks = listOf(
                Track(
                    "g", "Guitar 1", listOf(clip("a", "take.wav", 480L, 1000, off = 20, fi = true), clip("b", "take.wav", 5000L, 300, off = 40, fo = true)),
                    0.8f, type = TrackType.GUITAR, color = 5, pan = -0.4f, fx = fx, fxPreset = "Lead",
                ),
                Track("e", "Bass 1", emptyList(), type = TrackType.BASS, color = 2), // empty armed lane
                Track("i", "Loop", listOf(clip("d", "import.wav", 96000L, 77)), type = TrackType.AUDIO_IMPORT, color = 7),
            ),
        )
        store.save(p)
        val back = store.load(p.id)!!
        assertEquals(p, back)
        assertEquals(128, back.bpm)
        assertEquals(3, back.beatsPerBar)
        assertEquals(true, back.metronomeOn)
        assertEquals(true, back.loopOn)
        assertEquals(4800L, back.loopStart)
        assertEquals(96000L, back.loopEnd)
        assertEquals(2, back.countInBars)
        assertEquals(-12.5f, back.manualOffsetMs, 0f)
        assertEquals(false, back.snapToGrid)
        assertEquals(emptyList<Clip>(), back.tracks[1].clips)
        assertEquals(clip("a", "take.wav", 480L, 1000, off = 20, fi = true), back.tracks[0].clips[0])
        assertEquals(true, back.tracks[0].clips[1].fadeOut)
        assertArrayEquals(fx, back.tracks[0].fx, 0f)
        assertEquals(-0.4f, back.tracks[0].pan, 0f)
        assertEquals("Lead", back.tracks[0].fxPreset)
        assertEquals(TrackType.AUDIO_IMPORT, back.tracks[2].type)
    }

    @Test fun oldFormatMigratesToOneClipPerTrack() {
        val root = tmp.newFolder("projects")
        val store = ProjectStore(root)
        val dir = File(root, "old").also { it.mkdirs() }
        File(dir, "take_1.wav").outputStream().use { WavIO.writeFloatMono(it, FloatArray(4800), 48000) }
        File(dir, "take_2.wav").outputStream().use { WavIO.writeFloatMono(it, FloatArray(100), 48000) }
        File(dir, "project.json").writeText(
            "{\"id\":\"old\",\"name\":\"Legacy\",\"sampleRate\":48000,\"createdAt\":42,\"tracks\":[" +
                "{\"id\":\"a\",\"name\":\"Take 1\",\"wav\":\"take_1.wav\",\"start\":100,\"gain\":0.5,\"mute\":true,\"solo\":false}," +
                "{\"id\":\"b\",\"name\":\"Take 2\",\"wav\":\"take_2.wav\",\"start\":0,\"gain\":1.0,\"mute\":false,\"solo\":false}," +
                "{\"id\":\"c\",\"name\":\"Empty\",\"start\":0,\"gain\":1.0}]}"
        )
        val p = store.load("old")!!
        assertEquals(100, p.bpm)
        assertEquals(4, p.beatsPerBar)
        assertEquals(false, p.metronomeOn)
        assertEquals(false, p.loopOn)
        assertEquals(0, p.countInBars)
        assertEquals(true, p.snapToGrid)
        assertEquals(3, p.tracks.size)
        val t = p.tracks[0]
        assertEquals(1, t.clips.size)
        assertEquals("take_1.wav", t.clips[0].wav)
        assertEquals(100L, t.clips[0].start)
        assertEquals(0L, t.clips[0].srcOffset)
        assertEquals(4800L, t.clips[0].length) // from the WAV header
        assertEquals(100L, p.tracks[1].clips[0].length)
        assertEquals(emptyList<Clip>(), p.tracks[2].clips)
        assertEquals(0.5f, t.gain, 0f)
        assertEquals(true, t.mute)
        assertEquals(TrackType.VOICE, t.type)
        assertEquals(0, t.color)
        assertEquals(1, p.tracks[1].color)
        assertEquals(0f, t.pan, 0f)
        assertArrayEquals(Fx.defaults(TrackType.VOICE), t.fx, 0f)
        assertEquals("", t.fxPreset)
        assertEquals(4900L, p.lengthFrames)
        // The migration was stored: the file now has clips and loads identically.
        assertEquals(p, store.load("old"))
        assertEquals(true, File(dir, "project.json").readText().contains("\"clips\""))
    }

    @Test fun corruptProjectIsSkipped() {
        val root = tmp.newFolder("projects")
        val store = ProjectStore(root)
        val good = store.create("Good")
        File(root, "bad").also { it.mkdirs() }.resolve("project.json").writeText("{nope")
        assertEquals(listOf(good.id), store.list().map { it.id })
    }
}
