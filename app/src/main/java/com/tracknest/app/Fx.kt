package com.tracknest.app

import kotlin.math.log2
import kotlin.math.roundToInt

/** Valid range and defaults for every [FxParam] id, plus the preset tables. Pure Kotlin so it is unit-testable. */
object Fx {
    /** Index = param id. Booleans are 0..1; AMP_TYPE is 0..3. Mirrors the comments in [FxParam]. */
    val RANGES: Array<ClosedFloatingPointRange<Float>> = Array(FxParam.PARAM_COUNT) { FxRanges.min[it]..FxRanges.max[it] }

    /** Everything off; module settings at the engine's defaults. */
    fun defaults(type: TrackType): FloatArray = FxRanges.default.copyOf().also { p ->
        p[FxParam.GATE_THRESH_DB] = -60f
        p[FxParam.COMP_THRESH_DB] = -18f; p[FxParam.COMP_RATIO] = 3f; p[FxParam.COMP_MAKEUP_DB] = 0f
        p[FxParam.HPF_HZ] = 20f
        p[FxParam.AMP_TYPE] = if (type == TrackType.BASS) 3f else 0f
        p[FxParam.AMP_DRIVE] = 0.5f; p[FxParam.AMP_TONE] = 0.5f; p[FxParam.AMP_LEVEL] = 0.7f
        p[FxParam.DELAY_MS] = 350f; p[FxParam.DELAY_FEEDBACK] = 0.3f; p[FxParam.DELAY_MIX] = 0.25f
        p[FxParam.REVERB_SIZE] = 0.5f; p[FxParam.REVERB_MIX] = 0.2f
        p[FxParam.CHORUS_RATE_HZ] = 0.8f; p[FxParam.CHORUS_DEPTH] = 0.4f; p[FxParam.CHORUS_MIX] = 0.4f
    }
}

enum class FxCategory(val label: String, val color: Long) {
    GUITAR("Guitar", 0xFFFF8A4C), BASS("Bass", 0xFF4CC9F0), VOCAL("Vocal", 0xFFFF6FB5), ACOUSTIC("Acoustic", 0xFFE6C27A),
}

/** Guitar styles used as filter chips; [color] tints the generated card artwork. */
enum class Genre(val label: String, val color: Long) {
    CLEAN("Clean/Funk", 0xFF4FD6A7), BLUES("Blues", 0xFF5B8CFF), CLASSIC("Classic Rock", 0xFFFFB02E),
    INDIE("Indie/Brit", 0xFF8FE3FF), HARD("Hard Rock", 0xFFFF6B3D), METAL("Metal", 0xFFB0B8C8),
    DJENT("Djent", 0xFF7A5CFF), PUNK("Punk", 0xFFFF4D8D), GRUNGE("Grunge/Fuzz", 0xFFB5DE5A),
    SHOEGAZE("Shoegaze/Ambient", 0xFFC79BFF), BLACKGAZE("Blackgaze", 0xFF9AA4FF), MIDWEST_EMO("Midwest Emo", 0xFFFFC2A6),
    MATH_ROCK("Math Rock", 0xFF6EE7B7), JAZZ("Jazz", 0xFFE6C27A), COUNTRY("Country", 0xFFFFD166),
    SURF("Surf", 0xFF2EC4D6), REGGAE("Reggae", 0xFF7BD66B), LOFI("Lo-fi", 0xFFD9A28C),
}

class FxPreset(
    val name: String,
    val params: Map<Int, Float>,
    val category: FxCategory = FxCategory.GUITAR,
    val genre: Genre? = null,
) {
    val color: Long get() = genre?.color ?: category.color
}

private typealias Mod = List<Pair<Int, Float>>

object Presets {
    // Module helpers. Each returns the params of one chain stage switched on. The engine's HPF lives
    // inside the EQ stage, so eq() always switches EQ_ON.
    private fun gate(th: Float): Mod = listOf(FxParam.GATE_ON to 1f, FxParam.GATE_THRESH_DB to th)
    private fun comp(th: Float, ratio: Float, makeup: Float = 0f): Mod =
        listOf(FxParam.COMP_ON to 1f, FxParam.COMP_THRESH_DB to th, FxParam.COMP_RATIO to ratio, FxParam.COMP_MAKEUP_DB to makeup)
    private fun eq(low: Float = 0f, mid: Float = 0f, high: Float = 0f, hpf: Float = 20f): Mod = listOf(
        FxParam.EQ_ON to 1f, FxParam.EQ_LOW_DB to low, FxParam.EQ_MID_DB to mid, FxParam.EQ_HIGH_DB to high, FxParam.HPF_HZ to hpf,
    )
    private fun amp(type: Int, drive: Float, tone: Float = .5f, cab: Int = 0, level: Float = .7f): Mod = listOf(
        FxParam.AMP_ON to 1f, FxParam.AMP_TYPE to type.toFloat(), FxParam.AMP_DRIVE to drive, FxParam.AMP_TONE to tone,
        FxParam.AMP_LEVEL to level, FxParam.CAB_TYPE to cab.toFloat(),
    )
    private fun boost(db: Float): Mod = listOf(FxParam.BOOST_ON to 1f, FxParam.BOOST_DB to db)
    private fun od(drive: Float, tone: Float = .5f, level: Float = .6f): Mod =
        listOf(FxParam.OD_ON to 1f, FxParam.OD_DRIVE to drive, FxParam.OD_TONE to tone, FxParam.OD_LEVEL to level)
    private fun dist(drive: Float, tone: Float = .5f, level: Float = .5f): Mod =
        listOf(FxParam.DIST_ON to 1f, FxParam.DIST_DRIVE to drive, FxParam.DIST_TONE to tone, FxParam.DIST_LEVEL to level)
    private fun fuzz(type: Int, amt: Float, tone: Float = .5f, level: Float = .5f): Mod = listOf(
        FxParam.FUZZ_ON to 1f, FxParam.FUZZ_TYPE to type.toFloat(), FxParam.FUZZ_FUZZ to amt, FxParam.FUZZ_TONE to tone, FxParam.FUZZ_LEVEL to level,
    )
    private fun oct(sub: Float, dry: Float): Mod = listOf(FxParam.OCT_ON to 1f, FxParam.OCT_SUB to sub, FxParam.OCT_DRY to dry)
    private fun wahAuto(sens: Float, q: Float = 5f): Mod =
        listOf(FxParam.WAH_ON to 1f, FxParam.WAH_MODE to 0f, FxParam.WAH_SENS to sens, FxParam.WAH_Q to q)
    private fun chorus(rate: Float, depth: Float, mix: Float): Mod =
        listOf(FxParam.CHORUS_ON to 1f, FxParam.CHORUS_RATE_HZ to rate, FxParam.CHORUS_DEPTH to depth, FxParam.CHORUS_MIX to mix)
    private fun phaser(rate: Float, depth: Float, fb: Float): Mod =
        listOf(FxParam.PHASER_ON to 1f, FxParam.PHASER_RATE to rate, FxParam.PHASER_DEPTH to depth, FxParam.PHASER_FEEDBACK to fb)
    private fun flanger(rate: Float, depth: Float, fb: Float, mix: Float): Mod = listOf(
        FxParam.FLANGER_ON to 1f, FxParam.FLANGER_RATE to rate, FxParam.FLANGER_DEPTH to depth, FxParam.FLANGER_FEEDBACK to fb, FxParam.FLANGER_MIX to mix,
    )
    private fun trem(rate: Float, depth: Float, square: Boolean = false): Mod =
        listOf(FxParam.TREM_ON to 1f, FxParam.TREM_RATE to rate, FxParam.TREM_DEPTH to depth, FxParam.TREM_SHAPE to if (square) 1f else 0f)
    private fun vib(rate: Float, depth: Float): Mod = listOf(FxParam.VIB_ON to 1f, FxParam.VIB_RATE to rate, FxParam.VIB_DEPTH to depth)
    private fun lofi(bits: Float, reduce: Float, mix: Float): Mod =
        listOf(FxParam.LOFI_ON to 1f, FxParam.LOFI_BITS to bits, FxParam.LOFI_RATE_REDUCE to reduce, FxParam.LOFI_MIX to mix)
    private fun acoustic(body: Float, bright: Float): Mod =
        listOf(FxParam.ACOUSTIC_ON to 1f, FxParam.ACOUSTIC_BODY to body, FxParam.ACOUSTIC_BRIGHT to bright)
    /** type: 0 digital, 1 tape, 2 ping-pong. */
    private fun delay(type: Int, ms: Float, fb: Float, mix: Float): Mod = listOf(
        FxParam.DELAY_ON to 1f, FxParam.DELAY_TYPE to type.toFloat(), FxParam.DELAY_MS to ms, FxParam.DELAY_FEEDBACK to fb, FxParam.DELAY_MIX to mix,
    )
    /** type: 0 room, 1 hall, 2 plate, 3 spring. */
    private fun reverb(type: Int, size: Float, mix: Float): Mod =
        listOf(FxParam.REVERB_ON to 1f, FxParam.REVERB_TYPE to type.toFloat(), FxParam.REVERB_SIZE to size, FxParam.REVERB_MIX to mix)

    private fun g(name: String, genre: Genre, vararg mods: Mod) = FxPreset(name, mods.flatMap { it }.toMap(), FxCategory.GUITAR, genre)
    private fun c(name: String, cat: FxCategory, vararg mods: Mod) = FxPreset(name, mods.flatMap { it }.toMap(), cat, null)

    val guitar: List<FxPreset> = listOf(
        // Clean / Funk
        g("Glass Clean", Genre.CLEAN, comp(-20f, 3f, 2f), amp(0, .25f, .55f, 2), reverb(2, .4f, .16f)),
        g("Funk Snap", Genre.CLEAN, comp(-24f, 6f, 4f), eq(-2f, 1f, 4f, 80f), wahAuto(.65f, 4f), amp(0, .3f, .6f, 1), reverb(0, .25f, .08f)),
        g("Studio Sparkle", Genre.CLEAN, comp(-18f, 2.5f, 1f), amp(4, .2f, .6f, 2), chorus(.6f, .3f, .3f), reverb(2, .5f, .2f)),
        g("Dry", Genre.CLEAN),
        // Blues
        g("Warm Porch", Genre.BLUES, comp(-20f, 3f, 2f), amp(1, .35f, .45f, 1), reverb(3, .45f, .22f)),
        g("Smoky Roadhouse", Genre.BLUES, od(.4f, .45f, .6f), amp(1, .45f, .5f, 2), delay(1, 120f, .15f, .2f), reverb(3, .4f, .15f)),
        g("Slow Burn Lead", Genre.BLUES, boost(5f), od(.5f, .5f, .55f), amp(2, .5f, .5f, 2), delay(1, 380f, .3f, .22f), reverb(1, .55f, .22f)),
        // Classic rock
        g("Plexi Stack", Genre.CLASSIC, amp(5, .6f, .55f, 3), reverb(0, .3f, .1f)),
        g("Stack Thunder", Genre.CLASSIC, gate(-58f), boost(4f), amp(5, .75f, .55f, 3), eq(1f, 2f, 0f), reverb(0, .35f, .12f)),
        g("Arena Gold", Genre.CLASSIC, od(.35f, .55f, .55f), amp(5, .65f, .6f, 3), delay(0, 420f, .3f, .2f), reverb(2, .55f, .2f)),
        // Indie / Brit
        g("Chime Street", Genre.INDIE, comp(-20f, 3f, 2f), amp(4, .4f, .6f, 2), reverb(2, .45f, .18f)),
        g("Brit Jangle", Genre.INDIE, comp(-22f, 4f, 3f), amp(4, .55f, .65f, 2), delay(1, 360f, .3f, .22f), reverb(2, .4f, .15f)),
        g("Shimmer Pop", Genre.INDIE, od(.25f, .55f, .55f), amp(4, .4f, .6f, 2), chorus(.7f, .4f, .35f), reverb(1, .6f, .25f)),
        // Hard rock
        g("Iron Roar", Genre.HARD, gate(-55f), amp(5, .85f, .5f, 3), eq(1f, 2f, 1f, 70f), reverb(0, .25f, .08f)),
        g("Hot Wire", Genre.HARD, gate(-55f), boost(6f), dist(.45f, .55f, .5f), amp(1, .6f, .55f, 3), reverb(0, .3f, .1f)),
        g("Highway Fire", Genre.HARD, gate(-52f), od(.5f, .55f, .6f), amp(6, .65f, .55f, 3), delay(0, 300f, .25f, .18f), reverb(2, .4f, .12f)),
        // Metal
        g("Forge Rhythm", Genre.METAL, gate(-48f), boost(8f), amp(7, .85f, .5f, 3), eq(-2f, 3f, 2f, 90f)),
        g("Blackened Gate", Genre.METAL, gate(-42f), dist(.55f, .5f, .45f), amp(7, .9f, .45f, 3), eq(-3f, 4f, 1f, 110f)),
        g("Molten Lead", Genre.METAL, gate(-50f), boost(6f), amp(6, .85f, .55f, 3), eq(0f, 2f, 2f, 70f), delay(0, 380f, .3f, .22f), reverb(1, .5f, .18f)),
        // Djent
        g("Tight Piston", Genre.DJENT, gate(-40f), boost(10f), amp(7, .8f, .55f, 3), eq(-3f, 4f, 2f, 120f)),
        g("Chug Machine", Genre.DJENT, gate(-38f), od(.4f, .5f, .7f), boost(8f), amp(7, .95f, .5f, 3), eq(-4f, 3f, 3f, 130f)),
        g("Polyrhythm Clean", Genre.DJENT, comp(-22f, 4f, 3f), amp(0, .2f, .6f, 2), delay(2, 320f, .4f, .28f), reverb(2, .6f, .22f)),
        // Punk
        g("Three Chord Rush", Genre.PUNK, comp(-18f, 3f, 1f), amp(1, .75f, .6f, 3), reverb(0, .2f, .05f)),
        g("Garage Buzz", Genre.PUNK, dist(.6f, .55f, .5f), amp(1, .5f, .6f, 1), reverb(0, .25f, .08f)),
        g("Street Static", Genre.PUNK, gate(-55f), dist(.75f, .6f, .5f), amp(5, .55f, .6f, 3), eq(0f, 2f, 2f, 80f)),
        // Grunge / fuzz
        g("Sludge Wall", Genre.GRUNGE, fuzz(0, .8f, .45f, .5f), amp(5, .6f, .45f, 3), eq(2f, -2f, 0f, 60f)),
        g("Velvet Fuzz", Genre.GRUNGE, fuzz(1, .6f, .5f, .55f), amp(1, .4f, .5f, 2), reverb(3, .45f, .2f)),
        g("Octave Rumble", Genre.GRUNGE, fuzz(2, .7f, .55f, .5f), amp(2, .5f, .5f, 3), reverb(0, .3f, .1f)),
        // Shoegaze / ambient
        g("Wash Cathedral", Genre.SHOEGAZE, fuzz(0, .55f, .5f, .5f), amp(0, .4f, .5f, 2), chorus(.5f, .5f, .45f), delay(1, 520f, .5f, .4f), reverb(1, .9f, .45f)),
        g("Drift Veil", Genre.SHOEGAZE, amp(0, .2f, .5f, 2), phaser(.2f, .6f, .4f), delay(2, 600f, .5f, .35f), reverb(1, .85f, .5f)),
        g("Haze Bloom", Genre.SHOEGAZE, fuzz(1, .6f, .45f, .5f), amp(4, .35f, .5f, 2), flanger(.15f, .6f, .5f, .4f), vib(4f, .15f), reverb(1, .9f, .5f)),
        // Modern shoegaze
        g("Wall of Glass", Genre.SHOEGAZE, fuzz(0, .7f, .55f, .5f), amp(4, .45f, .55f, 2), vib(5f, .2f), delay(1, 460f, .55f, .4f), reverb(1, .95f, .55f)),
        g("Pedalboard Bloom", Genre.SHOEGAZE, comp(-22f, 3f, 2f), od(.45f, .5f, .55f), fuzz(1, .5f, .5f, .45f), amp(0, .35f, .5f, 2), chorus(.4f, .6f, .5f), delay(2, 540f, .5f, .35f), reverb(1, .9f, .5f)),
        g("Reverse Tide", Genre.SHOEGAZE, amp(0, .25f, .45f, 2), trem(3f, .35f), flanger(.08f, .7f, .55f, .35f), delay(1, 700f, .65f, .45f), reverb(1, .95f, .6f)),
        // Blackgaze
        g("Frostbloom", Genre.BLACKGAZE, gate(-48f), boost(6f), amp(6, .85f, .65f, 3), eq(-2f, -1f, 4f, 110f), delay(0, 380f, .3f, .2f), reverb(1, .9f, .45f)),
        g("Ash Choir", Genre.BLACKGAZE, gate(-50f), dist(.7f, .65f, .5f), amp(6, .75f, .7f, 3), chorus(.3f, .4f, .3f), reverb(1, .95f, .5f)),
        g("Dawn Tremolo", Genre.BLACKGAZE, gate(-46f), od(.5f, .6f, .6f), amp(7, .8f, .6f, 3), eq(-3f, 0f, 3f, 120f), delay(1, 420f, .4f, .3f), reverb(1, .9f, .5f)),
        g("Silver Cascade Clean", Genre.BLACKGAZE, comp(-20f, 3f, 2f), amp(0, .2f, .6f, 2), chorus(.5f, .45f, .4f), delay(2, 480f, .5f, .35f), reverb(1, .95f, .55f)),
        // Midwest emo
        g("Twinkle Porch", Genre.MIDWEST_EMO, comp(-24f, 4f, 3f), eq(-1f, 0f, 3f, 90f), amp(4, .2f, .65f, 2), chorus(.6f, .2f, .15f), reverb(2, .5f, .2f)),
        g("Basement Show", Genre.MIDWEST_EMO, od(.35f, .55f, .6f), amp(4, .55f, .6f, 2), reverb(0, .35f, .12f)),
        g("Slapback Diary", Genre.MIDWEST_EMO, comp(-22f, 3f, 2f), amp(0, .3f, .6f, 1), delay(0, 110f, .1f, .25f), reverb(2, .4f, .15f)),
        g("Open-Tuning Shimmer", Genre.MIDWEST_EMO, comp(-24f, 3f, 3f), amp(0, .2f, .7f, 2), chorus(.8f, .3f, .25f), delay(1, 380f, .35f, .25f), reverb(1, .7f, .3f)),
        // Math rock
        g("Tap Clean", Genre.MATH_ROCK, comp(-26f, 6f, 5f), eq(-2f, 1f, 4f, 100f), amp(0, .15f, .7f, 2), delay(0, 180f, .15f, .15f), reverb(0, .25f, .08f)),
        g("Odd Meter Crunch", Genre.MATH_ROCK, gate(-58f), comp(-22f, 3f, 2f), od(.4f, .6f, .6f), amp(4, .5f, .6f, 2), reverb(0, .3f, .1f)),
        g("Octave Spiral", Genre.MATH_ROCK, comp(-24f, 4f, 3f), oct(.4f, .8f), amp(0, .3f, .65f, 2), delay(2, 260f, .3f, .25f), reverb(2, .4f, .15f)),
        g("Glass Arpeggio", Genre.MATH_ROCK, comp(-26f, 5f, 4f), eq(0f, -1f, 5f, 120f), amp(4, .2f, .7f, 1), phaser(.5f, .3f, .2f), delay(0, 300f, .25f, .2f), reverb(2, .45f, .15f)),
        // Jazz
        g("Hollow Body Mellow", Genre.JAZZ, amp(8, .15f, .35f, 1), eq(2f, 0f, -4f), reverb(0, .3f, .12f)),
        g("Smooth Velvet", Genre.JAZZ, comp(-22f, 3f, 2f), amp(8, .2f, .4f, 1), chorus(.4f, .2f, .2f), reverb(2, .45f, .18f)),
        g("Bebop Dry", Genre.JAZZ, amp(8, .1f, .4f, 1), eq(1f, 1f, -3f, 60f)),
        // Country
        g("Twang Spark", Genre.COUNTRY, comp(-18f, 5f, 3f), eq(-1f, 0f, 3f, 90f), amp(0, .35f, .75f, 1), delay(0, 110f, .1f, .2f), reverb(3, .35f, .16f)),
        g("Nashville Sparkle", Genre.COUNTRY, comp(-20f, 4f, 2f), amp(4, .3f, .65f, 2), chorus(.5f, .25f, .25f), reverb(2, .45f, .18f)),
        g("Barnyard Crunch", Genre.COUNTRY, od(.3f, .6f, .55f), amp(1, .4f, .6f, 1), delay(0, 100f, .1f, .18f), reverb(3, .4f, .15f)),
        // Surf
        g("Tide Spring", Genre.SURF, amp(0, .35f, .6f, 1), trem(5f, .4f), reverb(3, .8f, .45f)),
        g("Reef Shiver", Genre.SURF, comp(-20f, 3f, 1f), amp(0, .3f, .65f, 1), trem(7f, .7f), reverb(3, .7f, .4f)),
        g("Wipeout Twang", Genre.SURF, comp(-18f, 4f, 2f), eq(0f, 0f, 3f, 80f), amp(0, .4f, .7f, 1), delay(1, 160f, .25f, .2f), reverb(3, .75f, .4f)),
        // Reggae
        g("Offbeat Skank", Genre.REGGAE, comp(-20f, 3f, 2f), amp(0, .2f, .45f, 2), delay(1, 380f, .4f, .28f), reverb(3, .3f, .12f)),
        g("Dub Echo", Genre.REGGAE, amp(0, .2f, .4f, 2), delay(1, 560f, .6f, .45f), reverb(3, .5f, .22f)),
        g("Island Warm", Genre.REGGAE, eq(3f, 0f, -2f), amp(8, .2f, .4f, 1), chorus(.5f, .25f, .25f), reverb(0, .3f, .12f)),
        // Lo-fi
        g("Dusty Cassette", Genre.LOFI, lofi(10f, 3f, .5f), amp(0, .25f, .35f, 1), delay(1, 340f, .35f, .25f), reverb(0, .4f, .18f)),
        g("Bedroom Tape", Genre.LOFI, lofi(12f, 2f, .4f), vib(3f, .2f), chorus(.4f, .3f, .3f), amp(8, .2f, .4f, 1), reverb(0, .35f, .15f)),
        g("Crunchy Radio", Genre.LOFI, lofi(8f, 5f, .5f), eq(-2f, 3f, -3f, 200f), amp(1, .3f, .45f, 1), reverb(0, .3f, .1f)),
    )

    val bass: List<FxPreset> = listOf(
        c("Direct Low", FxCategory.BASS, eq(0f, 0f, 0f, 30f), comp(-20f, 4f, 3f)),
        c("Studio Round", FxCategory.BASS, comp(-20f, 4f, 3f), amp(3, .3f, .45f, 4)),
        c("Rock Pillar", FxCategory.BASS, comp(-18f, 4f, 2f), od(.35f, .45f, .6f), amp(3, .6f, .5f, 4), eq(1f, 1f, 1f, 35f)),
        c("Gritty Growl", FxCategory.BASS, comp(-18f, 4f, 2f), fuzz(0, .55f, .45f, .55f), amp(3, .5f, .5f, 4)),
        c("Sub Synth Ride", FxCategory.BASS, comp(-20f, 5f, 3f), oct(.8f, .6f), fuzz(0, .3f, .4f, .5f), amp(3, .35f, .4f, 4)),
        c("Slap Sparkle", FxCategory.BASS, comp(-22f, 6f, 4f), eq(3f, -3f, 5f, 40f), amp(3, .3f, .6f, 4)),
    )

    val voice: List<FxPreset> = listOf(
        c("Clear Voice", FxCategory.VOCAL, eq(0f, 0f, 2f, 90f), comp(-20f, 3f, 4f), reverb(2, .45f, .15f)),
        c("Warm Studio", FxCategory.VOCAL, eq(2f, -1f, 1f, 80f), comp(-22f, 4f, 5f), reverb(2, .5f, .2f)),
        c("Pop Sheen", FxCategory.VOCAL, eq(-1f, 1f, 5f, 100f), comp(-24f, 4f, 5f), chorus(.6f, .2f, .15f), delay(0, 240f, .2f, .12f), reverb(2, .55f, .22f)),
        c("Rap Forward", FxCategory.VOCAL, gate(-55f), eq(1f, 3f, 2f, 110f), comp(-26f, 6f, 6f), delay(0, 180f, .15f, .1f), reverb(0, .2f, .06f)),
        c("Radio Phone", FxCategory.VOCAL, eq(-10f, 6f, -6f, 350f), comp(-24f, 6f, 6f), dist(.15f, .5f, .5f)),
        c("Big Hall Voice", FxCategory.VOCAL, eq(0f, 0f, 1f, 100f), comp(-20f, 3f, 3f), delay(0, 300f, .25f, .18f), reverb(1, .85f, .35f)),
        c("Double Shimmer", FxCategory.VOCAL, eq(0f, 0f, 3f, 100f), comp(-22f, 3f, 4f), chorus(.9f, .55f, .5f), reverb(2, .5f, .2f)),
        c("Raw", FxCategory.VOCAL),
    )

    val acoustic: List<FxPreset> = listOf(
        c("Acoustic From Electric", FxCategory.ACOUSTIC, comp(-20f, 3f, 2f), acoustic(.6f, .5f), reverb(0, .35f, .14f)),
        c("Mic'd Polish", FxCategory.ACOUSTIC, eq(1f, -1f, 2f, 80f), comp(-22f, 3f, 3f), acoustic(.5f, .55f), reverb(2, .45f, .18f)),
        c("Strum Bright", FxCategory.ACOUSTIC, comp(-20f, 4f, 3f), acoustic(.4f, .8f), chorus(.5f, .2f, .15f), reverb(1, .6f, .22f)),
        c("Fingerstyle Close", FxCategory.ACOUSTIC, comp(-24f, 2.5f, 2f), acoustic(.65f, .4f), reverb(0, .25f, .1f)),
    )

    val all: List<FxPreset> = guitar + bass + voice + acoustic

    fun byName(name: String): FxPreset? = all.firstOrNull { it.name == name }

    fun forCategory(cat: FxCategory): List<FxPreset> = all.filter { it.category == cat }

    fun categoryFor(type: TrackType): FxCategory = when (type) {
        TrackType.GUITAR -> FxCategory.GUITAR
        TrackType.BASS -> FxCategory.BASS
        else -> FxCategory.VOCAL
    }

    fun forType(type: TrackType): List<FxPreset> = forCategory(categoryFor(type))

    /** Preset a freshly added track starts with; imported audio starts dry. */
    fun defaultFor(type: TrackType): FxPreset? = when (type) {
        TrackType.GUITAR -> guitar.first()
        TrackType.BASS -> bass.first()
        TrackType.VOICE -> voice.first()
        TrackType.AUDIO_IMPORT -> null
    }

    fun apply(type: TrackType, preset: FxPreset?): FloatArray =
        Fx.defaults(type).also { p -> preset?.params?.forEach { (k, v) -> p[k] = v } }
}

/** User-saved tones as JSON (stored in app-private prefs). Decoding clamps every value to [Fx.RANGES]. */
object MyToneCodec {
    fun encode(tones: List<FxPreset>): String {
        val arr = org.json.JSONArray()
        for (t in tones) {
            val ps = org.json.JSONArray()
            for (i in 0 until FxParam.PARAM_COUNT) ps.put((t.params[i] ?: FxRanges.default[i]).toDouble())
            arr.put(org.json.JSONObject().put("name", t.name).put("category", t.category.name).put("params", ps))
        }
        return arr.toString()
    }

    fun decode(json: String?): List<FxPreset> {
        if (json.isNullOrBlank()) return emptyList()
        val arr = try { org.json.JSONArray(json) } catch (e: org.json.JSONException) { return emptyList() }
        val out = ArrayList<FxPreset>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name").trim().take(40)
            val ps = o.optJSONArray("params") ?: continue
            if (name.isEmpty()) continue
            val cat = FxCategory.values().firstOrNull { it.name == o.optString("category") } ?: FxCategory.GUITAR
            val m = HashMap<Int, Float>()
            for (k in 0 until FxParam.PARAM_COUNT) {
                val v = ps.optDouble(k, FxRanges.default[k].toDouble()).toFloat()
                val r = Fx.RANGES[k]
                m[k] = if (v.isNaN()) FxRanges.default[k] else v.coerceIn(r.start, r.endInclusive)
            }
            out += FxPreset(name, m, cat, null)
        }
        return out
    }
}

class Note(val name: String, val octave: Int, val cents: Float)

private val NOTE_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

/** Nearest equal-tempered note (A4 = 440 Hz) and how many cents [hz] is off it. */
fun noteFor(hz: Float): Note {
    val midi = 69.0 + 12.0 * log2(hz / 440.0)
    val n = midi.roundToInt()
    return Note(NOTE_NAMES[((n % 12) + 12) % 12], Math.floorDiv(n, 12) - 1, ((midi - n) * 100).toFloat())
}
