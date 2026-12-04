package com.tracknest.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetsTest {
    private val all = Presets.all

    @Test fun rangeTableCoversEveryParam() {
        assertEquals(FxParam.PARAM_COUNT, Fx.RANGES.size)
    }

    @Test fun presetsOnlyUseValidIdsAndRanges() {
        for (p in all) for ((id, v) in p.params) {
            assertTrue("${p.name}: bad id $id", id in 0 until FxParam.PARAM_COUNT)
            val r = Fx.RANGES[id]
            assertTrue("${p.name}: param $id = $v outside $r", v in r.start..r.endInclusive)
        }
    }

    @Test fun defaultsAreInRangeForEveryType() {
        for (type in TrackType.values()) {
            val d = Fx.defaults(type)
            assertEquals(FxParam.PARAM_COUNT, d.size)
            for (i in d.indices) assertTrue("$type param $i = ${d[i]}", d[i] in Fx.RANGES[i].start..Fx.RANGES[i].endInclusive)
        }
    }

    @Test fun defaultsMatchEngineValues() {
        val d = Fx.defaults(TrackType.GUITAR)
        assertEquals(-60f, d[FxParam.GATE_THRESH_DB], 0f)
        assertEquals(20f, d[FxParam.HPF_HZ], 0f)
        assertEquals(0.7f, d[FxParam.AMP_LEVEL], 0f)
        assertEquals(350f, d[FxParam.DELAY_MS], 0f)
        assertEquals(0.8f, d[FxParam.CHORUS_RATE_HZ], 0f)
        assertEquals(3f, Fx.defaults(TrackType.BASS)[FxParam.AMP_TYPE], 0f)
        assertEquals(0f, d[FxParam.AMP_ON], 0f)
    }

    @Test fun libraryHasAtLeastSixtyPresetsWithUniqueNames() {
        assertTrue("only ${all.size} presets", all.size >= 60)
        assertEquals(all.map { it.name }.toSet().size, all.size)
    }

    @Test fun everyGenreHasAtLeastTwoPresets() {
        for (g in Genre.values()) assertTrue("${g.label} has too few", Presets.guitar.count { it.genre == g } >= 2)
        for (c in FxCategory.values()) assertTrue(c.label, Presets.forCategory(c).isNotEmpty())
    }

    @Test fun guitarPresetsHaveGenresAndOthersDoNot() {
        assertTrue(Presets.guitar.all { it.genre != null && it.category == FxCategory.GUITAR })
        assertTrue((Presets.bass + Presets.voice + Presets.acoustic).all { it.genre == null })
    }

    @Test fun defaultsPerType() {
        assertEquals("Glass Clean", Presets.defaultFor(TrackType.GUITAR)?.name)
        assertEquals("Direct Low", Presets.defaultFor(TrackType.BASS)?.name)
        assertEquals("Clear Voice", Presets.defaultFor(TrackType.VOICE)?.name)
        assertEquals(null, Presets.defaultFor(TrackType.AUDIO_IMPORT))
    }

    @Test fun metalUsesGateAndMetalAmpOn4x12() {
        val p = Presets.byName("Forge Rhythm")!!.params
        assertEquals(1f, p[FxParam.GATE_ON])
        assertEquals(7f, p[FxParam.AMP_TYPE])
        assertEquals(3f, p[FxParam.CAB_TYPE])
    }

    @Test fun dryPresetEqualsDefaults() {
        assertTrue(Presets.apply(TrackType.GUITAR, Presets.byName("Dry")).contentEquals(Fx.defaults(TrackType.GUITAR)))
    }

    @Test fun hpfPresetsEnableEqStage() {
        // The engine runs the HPF inside the EQ stage, so EQ_ON must be set whenever HPF is raised.
        for (p in all) if ((p.params[FxParam.HPF_HZ] ?: 20f) > 20f) assertEquals(p.name, 1f, p.params[FxParam.EQ_ON])
    }
}
