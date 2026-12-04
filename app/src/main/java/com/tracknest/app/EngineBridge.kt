package com.tracknest.app

object EngineBridge {
    init {
        System.loadLibrary("tracknest")
    }

    external fun nativeVersion(): String
    external fun start(): Boolean
    external fun stop()
    external fun restart(): Boolean
    external fun sampleRate(): Int
    external fun clearTracks()
    external fun setTrack(index: Int, mono: FloatArray, startFrame: Long)
    external fun setTrackGain(index: Int, gain: Float)
    external fun setTrackMute(index: Int, mute: Boolean)
    external fun setTrackSolo(index: Int, solo: Boolean)
    external fun play(fromFrame: Long)
    external fun pause()
    external fun positionFrames(): Long
    external fun isPlaying(): Boolean
    external fun startRecording(wavPath: String): Boolean
    external fun stopRecording(): Long
    external fun setMonitoring(on: Boolean)
    external fun roundTripLatencyFrames(): Int
    external fun reportedLatencyMs(): Double
    external fun setLatencyOverrideFrames(frames: Int)
    external fun calibrate(): Int
    external fun xrunCount(): Int
    external fun dspSelfTest(): Boolean

    external fun setTrackPan(index: Int, pan: Float)                 // -1..1, constant-power
    external fun setTrackParam(index: Int, param: Int, value: Float) // see FxParam
    external fun setInputTrack(index: Int)    // track whose FX chain processes live input; -1 = dry
    external fun setInputGain(gain: Float)    // linear 0..64 (+36 dB), before recording and monitoring
    external fun setInputDevice(id: Int)      // AudioDeviceInfo id of the mic to record from; 0 = system default. Takes effect on the next start/restart
    external fun setNoiseReduction(on: Boolean) // 80 Hz high-pass + gentle expander on the input (recorded and monitored)
    external fun inputPeak(): Float           // peak abs since last call (post input gain)
    external fun trackPeak(index: Int): Float // peak abs of the track's output since last call
    external fun setMetronome(on: Boolean, bpm: Float, beatsPerBar: Int)
    external fun setMetronomeVolume(v: Float)
    external fun setTuner(on: Boolean)
    external fun tunerHz(): Float             // blocking-ish YIN on the calling thread; 0 = no pitch
    external fun renderMix(wavPath: String, totalFrames: Long): Boolean // blocking offline render

    // ---- engine v2 -------------------------------------------------------------------------
    // audio path / latency
    /** Tries the [AudioConfig]s (exclusive float, exclusive i16, exclusive-out/shared-in, shared) with
     *  input presets Unprocessed then VoicePerformance; a config wins when it survives 500 ms without a
     *  disconnect. Returns a human-readable log and leaves the engine running on the winner. Blocking
     *  (several seconds worst case): call off the main thread. */
    external fun probeConfigs(): String
    /** [AudioConfig.AUTO] (-1) or a config code to open on the next (re)start; falls back to shared. */
    external fun setPreferredConfig(code: Int)
    /** Config code the running streams were opened with (-1 = not running). */
    external fun activeConfig(): Int
    /** Smoothed 0..1 fraction of the burst time the audio callback uses. */
    external fun callbackLoad(): Float
    /** What the player hears: input + output latency in ms (buffer estimate if timestamps aren't ready). */
    external fun monitorLatencyMs(): Double
    /** User nudge added to take compensation, ms (+ = place takes earlier). */
    external fun setManualOffsetMs(ms: Float)
    /** Compensation (frames) applied to the most recent take, for debugging. */
    external fun lastTakeCompensationFrames(): Long
    // clips
    /** Registers an immutable mono buffer under [id] (0..1023). Re-loading an id is safe while playing. */
    external fun loadBuffer(id: Int, mono: FloatArray)
    /** Releases a buffer once no live clip table references it (deferred natively). */
    external fun freeBuffer(id: Int)
    /** Replaces the track's clips (max 64). Callable while playing: swapped in atomically. Clip i plays
     *  buffer bufIds[i] from sample offsets[i] for lengths[i] frames, placed at timeline starts[i]. */
    external fun setTrackClips(track: Int, bufIds: IntArray, starts: LongArray, offsets: LongArray, lengths: LongArray)
    /** Per-clip fade lengths in frames for the NEXT [setTrackClips] call on [track] (index = clip index; 0 = default 3 ms). */
    external fun setTrackClipFades(track: Int, fadeInFrames: IntArray, fadeOutFrames: IntArray)
    external fun setTrackCount(n: Int)
    // transport
    external fun seek(frame: Long)
    external fun setLoop(on: Boolean, startFrame: Long, endFrame: Long) // ignored below 2048 frames
    /** Bars of metronome count-in before [startRecording] actually starts capturing/transport. */
    external fun setCountIn(bars: Int)
    /** Copies new per-256-input-frame peaks (post input gain, since the last call) into [dst]; returns count. */
    external fun livePeaks(dst: FloatArray): Int
    // fx
    /** Chain wet/dry 0..1. Same value as [FxParam.BLEND] (so it persists in the track's fx array). */
    external fun setTrackBlend(index: Int, blend: Float)
}

/** Codes for [EngineBridge.setPreferredConfig] / [EngineBridge.activeConfig]. */
object AudioConfig {
    const val AUTO = -1
    const val EXCLUSIVE_FLOAT = 0          // exclusive out + in, Float
    const val EXCLUSIVE_I16 = 1            // exclusive out + in, 16-bit PCM
    const val EXCLUSIVE_OUT_SHARED_IN = 2  // exclusive out, shared in, Float
    const val SHARED = 3                   // shared out + in, Float (always available)
}

/** Parameter ids for [EngineBridge.setTrackParam]; identical to the C++ FxParam enum. Booleans are 0/1. */
object FxParam {
    const val GATE_ON = 0
    const val GATE_THRESH_DB = 1      // -80..0
    const val COMP_ON = 2
    const val COMP_THRESH_DB = 3      // -60..0
    const val COMP_RATIO = 4          // 1..20
    const val COMP_MAKEUP_DB = 5      // 0..24
    const val EQ_ON = 6
    const val EQ_LOW_DB = 7           // +-15, low shelf 120 Hz
    const val EQ_MID_DB = 8           // +-15, peaking 1 kHz
    const val EQ_HIGH_DB = 9          // +-15, high shelf 6 kHz
    const val HPF_HZ = 10             // 20..400 (20 = off)
    const val AMP_ON = 11
    const val AMP_TYPE = 12           // 0 clean-American, 1 crunch, 2 lead, 3 bass, 4 chime-British, 5 plexi, 6 hi-gain, 7 metal, 8 jazz
    const val AMP_DRIVE = 13          // 0..1
    const val AMP_TONE = 14           // 0..1
    const val AMP_LEVEL = 15          // 0..1
    const val DELAY_ON = 16
    const val DELAY_MS = 17           // 20..1500
    const val DELAY_FEEDBACK = 18     // 0..0.9
    const val DELAY_MIX = 19          // 0..1
    const val REVERB_ON = 20
    const val REVERB_SIZE = 21        // 0..1
    const val REVERB_MIX = 22         // 0..1
    const val CHORUS_ON = 23
    const val CHORUS_RATE_HZ = 24     // 0.1..5
    const val CHORUS_DEPTH = 25       // 0..1
    const val CHORUS_MIX = 26         // 0..1
    // ---- appended in engine v2 (ids 27+) ----
    const val BLEND = 27            // 0..1 chain wet/dry (1 = fully processed)
    const val WAH_ON = 28
    const val WAH_MODE = 29         // 0 auto (envelope), 1 fixed
    const val WAH_POS = 30          // 0..1 (fixed mode)
    const val WAH_SENS = 31         // 0..1 (auto mode)
    const val WAH_Q = 32            // 1..12
    const val BOOST_ON = 33
    const val BOOST_DB = 34         // 0..24
    const val OD_ON = 35
    const val OD_DRIVE = 36
    const val OD_TONE = 37
    const val OD_LEVEL = 38
    const val DIST_ON = 39
    const val DIST_DRIVE = 40
    const val DIST_TONE = 41
    const val DIST_LEVEL = 42
    const val FUZZ_ON = 43
    const val FUZZ_TYPE = 44        // 0 silicon, 1 germanium, 2 octave-up
    const val FUZZ_FUZZ = 45
    const val FUZZ_TONE = 46
    const val FUZZ_LEVEL = 47
    const val OCT_ON = 48
    const val OCT_SUB = 49
    const val OCT_DRY = 50
    const val CAB_TYPE = 51         // 0 direct (amp built-in rolloff), 1 1x12 open, 2 2x12, 3 4x12 closed, 4 bass 8x10
    const val PHASER_ON = 52
    const val PHASER_RATE = 53      // 0.05..8 Hz
    const val PHASER_DEPTH = 54
    const val PHASER_FEEDBACK = 55  // 0..0.9
    const val FLANGER_ON = 56
    const val FLANGER_RATE = 57     // 0.05..8 Hz
    const val FLANGER_DEPTH = 58
    const val FLANGER_FEEDBACK = 59 // -0.9..0.9
    const val FLANGER_MIX = 60
    const val TREM_ON = 61
    const val TREM_RATE = 62        // 0.5..15 Hz
    const val TREM_DEPTH = 63
    const val TREM_SHAPE = 64       // 0 sine, 1 square
    const val VIB_ON = 65
    const val VIB_RATE = 66         // 0.5..10 Hz
    const val VIB_DEPTH = 67
    const val LOFI_ON = 68
    const val LOFI_BITS = 69        // 4..16
    const val LOFI_RATE_REDUCE = 70 // 1..32 (sample-hold factor)
    const val LOFI_MIX = 71
    const val ACOUSTIC_ON = 72
    const val ACOUSTIC_BODY = 73
    const val ACOUSTIC_BRIGHT = 74
    const val DELAY_TYPE = 75       // 0 digital, 1 tape, 2 ping-pong
    const val REVERB_TYPE = 76      // 0 room, 1 hall, 2 plate, 3 spring
    const val PARAM_COUNT = 77
}

/** Default / min / max per [FxParam] id (index = id); mirrors fxInfo() in Fx.h. Booleans are 0..1, enums are integers. */
object FxRanges {
    // {default, min, max} per id, same order as the C++ table.
    private val T: Array<FloatArray> = arrayOf(
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(-60f, -80f, 0f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(-18f, -60f, 0f),
        floatArrayOf(3f, 1f, 20f),
        floatArrayOf(0f, 0f, 24f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(0f, -15f, 15f),
        floatArrayOf(0f, -15f, 15f),
        floatArrayOf(0f, -15f, 15f),
        floatArrayOf(20f, 20f, 400f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(0f, 0f, 8f),
        floatArrayOf(0.5f, 0f, 1f),
        floatArrayOf(0.5f, 0f, 1f),
        floatArrayOf(0.7f, 0f, 1f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(350f, 20f, 1500f),
        floatArrayOf(0.3f, 0f, 0.9f),
        floatArrayOf(0.25f, 0f, 1f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(0.5f, 0f, 1f),
        floatArrayOf(0.2f, 0f, 1f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(0.8f, 0.1f, 5f),
        floatArrayOf(0.4f, 0f, 1f),
        floatArrayOf(0.4f, 0f, 1f),
        floatArrayOf(1f, 0f, 1f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(0.5f, 0f, 1f),
        floatArrayOf(0.5f, 0f, 1f),
        floatArrayOf(5f, 1f, 12f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(6f, 0f, 24f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(0.5f, 0f, 1f),
        floatArrayOf(0.5f, 0f, 1f),
        floatArrayOf(0.6f, 0f, 1f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(0.5f, 0f, 1f),
        floatArrayOf(0.5f, 0f, 1f),
        floatArrayOf(0.5f, 0f, 1f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(0f, 0f, 2f),
        floatArrayOf(0.6f, 0f, 1f),
        floatArrayOf(0.5f, 0f, 1f),
        floatArrayOf(0.5f, 0f, 1f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(0.7f, 0f, 1f),
        floatArrayOf(0.8f, 0f, 1f),
        floatArrayOf(0f, 0f, 4f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(0.5f, 0.05f, 8f),
        floatArrayOf(0.6f, 0f, 1f),
        floatArrayOf(0.4f, 0f, 0.9f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(0.3f, 0.05f, 8f),
        floatArrayOf(0.6f, 0f, 1f),
        floatArrayOf(0.4f, -0.9f, 0.9f),
        floatArrayOf(0.5f, 0f, 1f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(5f, 0.5f, 15f),
        floatArrayOf(0.5f, 0f, 1f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(5f, 0.5f, 10f),
        floatArrayOf(0.5f, 0f, 1f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(8f, 4f, 16f),
        floatArrayOf(4f, 1f, 32f),
        floatArrayOf(1f, 0f, 1f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(0.5f, 0f, 1f),
        floatArrayOf(0.5f, 0f, 1f),
        floatArrayOf(0f, 0f, 2f),
        floatArrayOf(0f, 0f, 3f),
    )
    val default: FloatArray = FloatArray(T.size) { T[it][0] }
    val min: FloatArray = FloatArray(T.size) { T[it][1] }
    val max: FloatArray = FloatArray(T.size) { T[it][2] }
}
