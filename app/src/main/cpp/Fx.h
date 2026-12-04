// Per-track / live-input effects chain. Pure C++ (no Android/Oboe) so it can be tested off-device.
//
// Signal flow (mono until the chorus, which makes the stereo image):
//   Gate -> Wah -> Comp -> Boost -> Overdrive -> Distortion -> Fuzz -> Octaver -> Amp -> Cab ->
//   Acoustic -> EQ(HPF + 3 bands) -> Phaser -> Flanger -> Tremolo -> Vibrato -> Chorus ->
//   Lo-fi -> Delay -> Reverb -> Blend (chain-level wet/dry against the untouched input).
// A stage that is off costs nothing (one branch); with every stage off the chain is bit-transparent.
#pragma once

#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <vector>

// Parameter ids. MUST stay identical to `object FxParam` in EngineBridge.kt. Append only: saved
// projects store these by index.
namespace FxParam {
enum : int {
    GATE_ON = 0, GATE_THRESH_DB,
    COMP_ON, COMP_THRESH_DB, COMP_RATIO, COMP_MAKEUP_DB,
    EQ_ON, EQ_LOW_DB, EQ_MID_DB, EQ_HIGH_DB, HPF_HZ,
    AMP_ON, AMP_TYPE, AMP_DRIVE, AMP_TONE, AMP_LEVEL,
    DELAY_ON, DELAY_MS, DELAY_FEEDBACK, DELAY_MIX,
    REVERB_ON, REVERB_SIZE, REVERB_MIX,
    CHORUS_ON, CHORUS_RATE_HZ, CHORUS_DEPTH, CHORUS_MIX,
    // ---- appended in engine v2 (ids 27+) ----
    BLEND,                                                         // 27
    WAH_ON, WAH_MODE, WAH_POS, WAH_SENS, WAH_Q,                    // 28..32
    BOOST_ON, BOOST_DB,                                            // 33..34
    OD_ON, OD_DRIVE, OD_TONE, OD_LEVEL,                            // 35..38
    DIST_ON, DIST_DRIVE, DIST_TONE, DIST_LEVEL,                    // 39..42
    FUZZ_ON, FUZZ_TYPE, FUZZ_FUZZ, FUZZ_TONE, FUZZ_LEVEL,          // 43..47
    OCT_ON, OCT_SUB, OCT_DRY,                                      // 48..50
    CAB_TYPE,                                                      // 51
    PHASER_ON, PHASER_RATE, PHASER_DEPTH, PHASER_FEEDBACK,         // 52..55
    FLANGER_ON, FLANGER_RATE, FLANGER_DEPTH, FLANGER_FEEDBACK, FLANGER_MIX,  // 56..60
    TREM_ON, TREM_RATE, TREM_DEPTH, TREM_SHAPE,                    // 61..64
    VIB_ON, VIB_RATE, VIB_DEPTH,                                   // 65..67
    LOFI_ON, LOFI_BITS, LOFI_RATE_REDUCE, LOFI_MIX,                // 68..71
    ACOUSTIC_ON, ACOUSTIC_BODY, ACOUSTIC_BRIGHT,                   // 72..74
    DELAY_TYPE,                                                    // 75
    REVERB_TYPE,                                                   // 76
    PARAM_COUNT  // 77
};
}
static_assert(FxParam::PARAM_COUNT == 77, "param ids are an external contract");
static_assert(FxParam::AMP_ON == 11 && FxParam::DELAY_ON == 16 && FxParam::CHORUS_ON == 23 &&
                  FxParam::BLEND == 27 && FxParam::REVERB_TYPE == 76, "ids");

struct FxParamInfo { float def, lo, hi; };
// Mirrored by `object FxRanges` in EngineBridge.kt (min / max / default arrays). Keep in sync.
inline const FxParamInfo& fxInfo(int i) {
    static const FxParamInfo t[FxParam::PARAM_COUNT] = {
        {0, 0, 1}, {-60, -80, 0},                                     // 0..1 gate
        {0, 0, 1}, {-18, -60, 0}, {3, 1, 20}, {0, 0, 24},             // 2..5 comp
        {0, 0, 1}, {0, -15, 15}, {0, -15, 15}, {0, -15, 15}, {20, 20, 400},  // 6..10 eq
        {0, 0, 1}, {0, 0, 8}, {0.5f, 0, 1}, {0.5f, 0, 1}, {0.7f, 0, 1},       // 11..15 amp (type 0..8)
        {0, 0, 1}, {350, 20, 1500}, {0.3f, 0, 0.9f}, {0.25f, 0, 1},   // 16..19 delay
        {0, 0, 1}, {0.5f, 0, 1}, {0.2f, 0, 1},                        // 20..22 reverb
        {0, 0, 1}, {0.8f, 0.1f, 5}, {0.4f, 0, 1}, {0.4f, 0, 1},       // 23..26 chorus
        {1, 0, 1},                                                    // 27 blend
        {0, 0, 1}, {0, 0, 1}, {0.5f, 0, 1}, {0.5f, 0, 1}, {5, 1, 12}, // 28..32 wah
        {0, 0, 1}, {6, 0, 24},                                        // 33..34 boost
        {0, 0, 1}, {0.5f, 0, 1}, {0.5f, 0, 1}, {0.6f, 0, 1},          // 35..38 overdrive
        {0, 0, 1}, {0.5f, 0, 1}, {0.5f, 0, 1}, {0.5f, 0, 1},          // 39..42 distortion
        {0, 0, 1}, {0, 0, 2}, {0.6f, 0, 1}, {0.5f, 0, 1}, {0.5f, 0, 1},  // 43..47 fuzz
        {0, 0, 1}, {0.7f, 0, 1}, {0.8f, 0, 1},                        // 48..50 octaver
        {0, 0, 4},                                                    // 51 cab
        {0, 0, 1}, {0.5f, 0.05f, 8}, {0.6f, 0, 1}, {0.4f, 0, 0.9f},   // 52..55 phaser
        {0, 0, 1}, {0.3f, 0.05f, 8}, {0.6f, 0, 1}, {0.4f, -0.9f, 0.9f}, {0.5f, 0, 1},  // 56..60 flanger
        {0, 0, 1}, {5, 0.5f, 15}, {0.5f, 0, 1}, {0, 0, 1},            // 61..64 tremolo
        {0, 0, 1}, {5, 0.5f, 10}, {0.5f, 0, 1},                       // 65..67 vibrato
        {0, 0, 1}, {8, 4, 16}, {4, 1, 32}, {1, 0, 1},                 // 68..71 lo-fi
        {0, 0, 1}, {0.5f, 0, 1}, {0.5f, 0, 1},                        // 72..74 acoustic
        {0, 0, 2},                                                    // 75 delay type
        {0, 0, 3},                                                    // 76 reverb type
    };
    return t[i];
}
inline void fxDefaults(std::atomic<float>* p) {
    for (int i = 0; i < FxParam::PARAM_COUNT; i++) p[i].store(fxInfo(i).def, std::memory_order_relaxed);
}
// Trust boundary (JNI): clamps to the documented range; NaN -> default.
inline float fxClamp(int i, float v) {
    const FxParamInfo& f = fxInfo(i);
    if (!(v == v)) return f.def;
    return v < f.lo ? f.lo : (v > f.hi ? f.hi : v);
}

// RBJ cookbook biquad, transposed direct form II. Double state: low-frequency HPFs stay clean.
struct Biquad {
    double b0 = 1, b1 = 0, b2 = 0, a1 = 0, a2 = 0, z1 = 0, z2 = 0;
    inline float process(float x) {
        double y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        return static_cast<float>(y);
    }
    void reset() { z1 = z2 = 0; }
    void setLowpass(double fs, double f0, double q);
    void setHighpass(double fs, double f0, double q);
    void setPeaking(double fs, double f0, double q, double db);
    void setLowShelf(double fs, double f0, double db);   // slope S = 1
    void setHighShelf(double fs, double f0, double db);  // slope S = 1
};

// Sine/cosine phasor (rotation recurrence); renormalise once per block.
struct Phasor {
    float x = 1, y = 0;
    inline void step(float cs, float sn) { const float nx = x * cs - y * sn; y = x * sn + y * cs; x = nx; }
    void fix() { const float r2 = x * x + y * y; if (r2 > 0.f) { const float k = 1.f / std::sqrt(r2); x *= k; y *= k; } }
    void reset() { x = 1; y = 0; }
};

class FxChain {
public:
    static constexpr int kBlock = 256;

    // Allocates every buffer. Not real-time safe; call with the audio stream stopped.
    void prepare(int sampleRate);
    // Clears filter state and (for enabled stages) delay/reverb/chorus memory. Real-time safe.
    void flush(const std::atomic<float>* params);
    // Seconds an enabled chain can keep ringing after its input goes silent (0 = nothing enabled).
    // Capped at 3 s: delay/reverb tails; other stages (comp release, wah, flanger feedback...) 0.3 s.
    static float tailSeconds(const std::atomic<float>* params);
    // Mono in -> stereo out. No allocation. `in` must not alias outL/outR.
    void process(const float* in, float* outL, float* outR, int n, const std::atomic<float>* params);

private:
    enum Stage { GATE, WAH, COMP, BOOST, OD, DIST, FUZZ, OCT, AMP, CAB, ACOUSTIC, EQ, PHASER, FLANGER,
                 TREM, VIB, CHORUS, LOFI, DELAY, REVERB, STAGES };
    void resetStage(int s);
    void gate(float* w, int m, const float* p);
    void wah(float* w, int m, const float* p);
    void comp(float* w, int m, const float* p);
    void boost(float* w, int m, const float* p);
    void overdrive(float* w, int m, const float* p);
    void distortion(float* w, int m, const float* p);
    void fuzz(float* w, int m, const float* p);
    void octaver(float* w, int m, const float* p);
    void amp(float* w, int m, const float* p, bool internalCab);
    void cab(float* w, int m, const float* p);
    void acoustic(float* w, int m, const float* p);
    void eq(float* w, int m, const float* p);
    void phaser(float* w, int m, const float* p);
    void flanger(float* w, int m, const float* p);
    void tremolo(float* w, int m, const float* p);
    void vibrato(float* w, int m, const float* p);
    void chorus(const float* w, float* L, float* R, int m, const float* p);
    void lofi(float* L, float* R, int m, const float* p);
    void delay(float* L, float* R, int m, const float* p);
    void reverb(float* L, float* R, int m, const float* p);

    int sr = 0;
    float work[kBlock];
    bool wasOn[STAGES] = {};

    // gate
    float gEnv = 0, gGain = 1, gAtt = 0, gRel = 0, gOpen = 0, gClose = 0;
    int gHold = 0, gHoldN = 0;
    // wah: TPT state-variable bandpass, centre swept by an envelope follower or a fixed position
    float wEnv = 0, wPos = 0.5f, wIc1 = 0, wIc2 = 0, wAtt = 0, wRel = 0;
    // compressor
    float cMs = 0, cGr = 0, cMk = 1, cKms = 0, cKa = 0, cKr = 0, cKmk = 0;
    bool cSnap = true;
    // boost
    float bG = 1;
    bool bSnap = true;
    // pedals (overdrive / distortion / fuzz share the layout)
    struct Pedal {
        Biquad hp, pk, dc, lp1, lp2;
        float g = 1, lvl = 0, toneC = 1e9f;
        int typeC = -1;
        bool snap = true;
        void reset() { hp.reset(); pk.reset(); dc.reset(); lp1.reset(); lp2.reset(); snap = true; }
    };
    Pedal pOd, pDist, pFuzz;
    // octaver
    Biquad oTrk1, oTrk2, oSub1, oSub2;
    float oPe = 0, oEnv = 0, oEnvK = 0, oDecay = 0;
    int oState = 0;
    bool oFlip = false;
    // eq
    Biquad eHpf, eLow, eMid, eHigh;
    float eHpfC = -1, eLowC = 1e9f, eMidC = 1e9f, eHighC = 1e9f;
    // amp
    int aType = -1;
    float aToneC = 1e9f, aG = 1, aLvl = 0, aPrev = 0, aK = 0;
    bool aSnap = true;
    Biquad aPreHp, aPrePk, aLow, aToneLo, aToneHi, aOs1, aOs2, aCabHp, aCabLp1, aCabLp2;
    // cab (speaker models)
    int cbType = -1;
    Biquad cbHp, cbPk1, cbPk2, cbLp1, cbLp2;
    // acoustic body
    Biquad acHp, acBody, acBody2, acBox, acAir;
    float acBodyC = -1, acBrightC = -1;
    // phaser: 4 first-order allpass stages + feedback
    float phZ[4] = {}, phFb = 0;
    Phasor phLfo;
    // flanger / vibrato delay lines
    std::vector<float> flBuf, vbBuf;
    int flW = 0, vbW = 0;
    float flFb = 0;
    Phasor flLfo, vbLfo;
    // tremolo
    Phasor trLfo;
    // chorus
    std::vector<float> chBuf;
    int chW = 0;
    Phasor chLfo;
    // lo-fi (per channel)
    float lfHold[2] = {}, lfCnt[2] = {};
    // delay
    std::vector<float> dBuf[2];
    int dW = 0, dSize = 0;
    float dCur = 0, dLp[2] = {};
    Phasor dWob, dFlut;
    bool dSnap = true;
    // reverb (Freeverb-style: 8 damped combs in parallel -> 4 allpasses in series, per channel)
    struct Comb { std::vector<float> b; int i = 0; float store = 0; };
    struct Allpass { std::vector<float> b; int i = 0; };
    Comb rc[2][8];
    Allpass ra[2][4];
};
