package com.tracknest.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MyToneCodecTest {
    @Test fun roundTripKeepsNameCategoryAndEveryParam() {
        val fx = Presets.apply(TrackType.GUITAR, Presets.byName("Frostbloom"))
        val tone = FxPreset("Night drive", fx.indices.associateWith { fx[it] }, FxCategory.GUITAR, null)
        val back = MyToneCodec.decode(MyToneCodec.encode(listOf(tone)))
        assertEquals(1, back.size)
        assertEquals("Night drive", back[0].name)
        assertEquals(FxCategory.GUITAR, back[0].category)
        for (i in fx.indices) assertEquals("param $i", fx[i], back[0].params[i]!!, 1e-6f)
    }

    @Test fun decodeClampsOutOfRangeAndSkipsGarbage() {
        val bad = """[{"name":"x","category":"BASS","params":[999,-999]}, {"params":[1]}, 5]"""
        val got = MyToneCodec.decode(bad)
        assertEquals(1, got.size)
        assertEquals(FxCategory.BASS, got[0].category)
        for ((id, v) in got[0].params) {
            val r = Fx.RANGES[id]
            assertTrue("param $id = $v outside $r", v in r.start..r.endInclusive)
        }
        assertTrue(MyToneCodec.decode("not json").isEmpty())
        assertTrue(MyToneCodec.decode(null).isEmpty())
    }
}
