#include "Fx.h"

#include <algorithm>

namespace {
constexpr double kPi = 3.14159265358979323846;
inline float dbToLin(float db) { return std::exp(db * 0.11512925f); }
inline float onePole(double seconds, int sr) { return 1.0f - std::exp(-1.0f / static_cast<float>(seconds * sr)); }
inline double clampF(double f, double fs) { return std::min(f, fs * 0.49); }
inline int roundInt(float v, int lo, int hi) { return std::min(hi, std::max(lo, static_cast<int>(v + 0.5f))); }

// tanh approximation (Pade), exact +-1 at |x| >= 3; plenty for a waveshaper.
inline float fastTanh(float x) {
    if (x > 3.f) return 1.f;
    if (x < -3.f) return -1.f;
    const float x2 = x * x;
    return x * (27.f + x2) / (27.f + 9.f * x2);
}
inline float softClip(float x) {  // cubic, saturates at +-1 with a continuous slope
    if (x > 1.f) return 1.f;
    if (x < -1.f) return -1.f;
    return 1.5f * (x - x * x * x * (1.f / 3.f));
}
// Linear-interpolated read `d` samples behind write index `w` of a circular buffer.
inline float readDelay(const float* b, int size, int w, float d) {
    float rp = static_cast<float>(w) - d;
    while (rp < 0) rp += size;
    // rp can round up to exactly `size`; wrap rp itself so the fraction below stays in [0,1).
    while (rp >= size) rp -= size;
    int i0 = static_cast<int>(rp);
    if (i0 >= size) i0 = size - 1;
    const int i1 = i0 + 1 >= size ? 0 : i0 + 1;
    const float fr = rp - static_cast<float>(i0);
    return b[i0] + fr * (b[i1] - b[i0]);
}
// Stage enable flags from a plain parameter snapshot. Index = FxChain::Stage (processing order).
}  // namespace

// ---------------------------------------------------------------- biquad designs (RBJ)

void Biquad::setLowpass(double fs, double f0, double q) {
    double w = 2 * kPi * clampF(f0, fs) / fs, cw = std::cos(w), al = std::sin(w) / (2 * q), a0 = 1 + al;
    b0 = (1 - cw) / 2 / a0; b1 = (1 - cw) / a0; b2 = b0; a1 = -2 * cw / a0; a2 = (1 - al) / a0;
}
void Biquad::setHighpass(double fs, double f0, double q) {
    double w = 2 * kPi * clampF(f0, fs) / fs, cw = std::cos(w), al = std::sin(w) / (2 * q), a0 = 1 + al;
    b0 = (1 + cw) / 2 / a0; b1 = -(1 + cw) / a0; b2 = b0; a1 = -2 * cw / a0; a2 = (1 - al) / a0;
}
void Biquad::setPeaking(double fs, double f0, double q, double db) {
    double A = std::pow(10.0, db / 40), w = 2 * kPi * clampF(f0, fs) / fs, cw = std::cos(w);
    double al = std::sin(w) / (2 * q), a0 = 1 + al / A;
    b0 = (1 + al * A) / a0; b1 = -2 * cw / a0; b2 = (1 - al * A) / a0; a1 = b1; a2 = (1 - al / A) / a0;
}
void Biquad::setLowShelf(double fs, double f0, double db) {
    double A = std::pow(10.0, db / 40), w = 2 * kPi * clampF(f0, fs) / fs, cw = std::cos(w);
    double tsa = 2 * std::sqrt(A) * (std::sin(w) / std::sqrt(2.0));  // S = 1
    double a0 = (A + 1) + (A - 1) * cw + tsa;
    b0 = A * ((A + 1) - (A - 1) * cw + tsa) / a0;
    b1 = 2 * A * ((A - 1) - (A + 1) * cw) / a0;
    b2 = A * ((A + 1) - (A - 1) * cw - tsa) / a0;
    a1 = -2 * ((A - 1) + (A + 1) * cw) / a0;
    a2 = ((A + 1) + (A - 1) * cw - tsa) / a0;
}
void Biquad::setHighShelf(double fs, double f0, double db) {
    double A = std::pow(10.0, db / 40), w = 2 * kPi * clampF(f0, fs) / fs, cw = std::cos(w);
    double tsa = 2 * std::sqrt(A) * (std::sin(w) / std::sqrt(2.0));
    double a0 = (A + 1) - (A - 1) * cw + tsa;
    b0 = A * ((A + 1) + (A - 1) * cw + tsa) / a0;
    b1 = -2 * A * ((A - 1) + (A + 1) * cw) / a0;
    b2 = A * ((A + 1) + (A - 1) * cw - tsa) / a0;
    a1 = 2 * ((A - 1) - (A + 1) * cw) / a0;
    a2 = ((A + 1) - (A - 1) * cw - tsa) / a0;
}

// ---------------------------------------------------------------- stage flags

namespace {
// Processing order == FxChain::Stage order. Cab has no ON param: it is on for CAB_TYPE >= 1.
constexpr int kOnId[] = {FxParam::GATE_ON, FxParam::WAH_ON, FxParam::COMP_ON, FxParam::BOOST_ON,
                         FxParam::OD_ON, FxParam::DIST_ON, FxParam::FUZZ_ON, FxParam::OCT_ON,
                         FxParam::AMP_ON, -1 /*cab*/, FxParam::ACOUSTIC_ON, FxParam::EQ_ON,
                         FxParam::PHASER_ON, FxParam::FLANGER_ON, FxParam::TREM_ON, FxParam::VIB_ON,
                         FxParam::CHORUS_ON, FxParam::LOFI_ON, FxParam::DELAY_ON, FxParam::REVERB_ON};
template <class P>
inline bool stageOn(const P* p, int s, float (*ld)(const P&)) {
    return kOnId[s] >= 0 ? ld(p[kOnId[s]]) > 0.5f : ld(p[FxParam::CAB_TYPE]) > 0.5f;
}
inline float ldAtomic(const std::atomic<float>& a) { return a.load(std::memory_order_relaxed); }
}  // namespace

float FxChain::tailSeconds(const std::atomic<float>* params) {
    if (params[FxParam::DELAY_ON].load(std::memory_order_relaxed) > 0.5f ||
        params[FxParam::REVERB_ON].load(std::memory_order_relaxed) > 0.5f) return 3.f;
    for (int s = 0; s < STAGES; s++)
        if (stageOn<std::atomic<float>>(params, s, ldAtomic)) return 0.3f;
    return 0.f;
}

// ---------------------------------------------------------------- setup

void FxChain::prepare(int rate) {
    sr = rate;
    if (rate <= 0) return;
    gAtt = onePole(0.001, rate);   gRel = onePole(0.080, rate);
    gOpen = onePole(0.001, rate);  gClose = onePole(0.030, rate);
    gHoldN = static_cast<int>(0.030 * rate);
    wAtt = onePole(0.004, rate);   wRel = onePole(0.060, rate);
    cKms = onePole(0.005, rate);   cKa = onePole(0.010, rate);
    cKr = onePole(0.120, rate);    cKmk = onePole(0.020, rate);
    aK = onePole(0.010, rate);
    oEnvK = onePole(0.015, rate);
    oDecay = std::exp(-1.f / (0.04f * rate));
    // Octaver tracker (fundamental isolation) and sub smoother: 4th-order Butterworth lowpasses.
    oTrk1.setLowpass(rate, 330, 0.5412); oTrk2.setLowpass(rate, 330, 1.3066);
    oSub1.setLowpass(rate, 180, 0.5412); oSub2.setLowpass(rate, 180, 1.3066);
    acHp.setHighpass(rate, 60, 0.7071);

    chBuf.assign(static_cast<size_t>(0.030 * rate) + 8, 0.f);
    flBuf.assign(static_cast<size_t>(0.015 * rate) + 8, 0.f);
    vbBuf.assign(static_cast<size_t>(0.012 * rate) + 8, 0.f);
    dSize = static_cast<int>(1.5 * rate) + 4;
    for (auto& b : dBuf) b.assign(static_cast<size_t>(dSize), 0.f);

    // Comb/allpass lengths (samples @44.1 kHz, scaled to the actual rate); right channel is offset
    // by a fixed stereo spread. Mutually prime-ish values keep the modes from stacking.
    static const int kComb[8] = {1109, 1171, 1249, 1327, 1399, 1471, 1531, 1601};
    static const int kAp[4] = {547, 433, 337, 229};
    const double sc = rate / 44100.0;
    const int spread = static_cast<int>(std::lround(29 * sc));
    for (int c = 0; c < 2; c++) {
        for (int i = 0; i < 8; i++) {
            rc[c][i].b.assign(static_cast<size_t>(std::lround(kComb[i] * sc)) + c * spread, 0.f);
            rc[c][i].i = 0; rc[c][i].store = 0;
        }
        for (int i = 0; i < 4; i++) {
            ra[c][i].b.assign(static_cast<size_t>(std::lround(kAp[i] * sc)) + c * spread, 0.f);
            ra[c][i].i = 0;
        }
    }
    for (int s = 0; s < STAGES; s++) { resetStage(s); wasOn[s] = false; }
    aType = -1; eHpfC = -1; eLowC = eMidC = eHighC = aToneC = 1e9f;
    cbType = -1; acBodyC = acBrightC = -1;
}

void FxChain::resetStage(int s) {
    switch (s) {
        case GATE: gEnv = 0; gGain = 1; gHold = gHoldN; break;  // starts open: no clipped first note
        case WAH: wEnv = 0; wPos = 0.5f; wIc1 = wIc2 = 0; break;
        case COMP: cMs = 0; cGr = 0; cSnap = true; break;
        case BOOST: bSnap = true; break;
        case OD: pOd.reset(); pOd.toneC = 1e9f; pOd.typeC = -1; break;
        case DIST: pDist.reset(); pDist.toneC = 1e9f; pDist.typeC = -1; break;
        case FUZZ: pFuzz.reset(); pFuzz.toneC = 1e9f; pFuzz.typeC = -1; break;
        case OCT:
            oTrk1.reset(); oTrk2.reset(); oSub1.reset(); oSub2.reset();
            oPe = 0; oEnv = 0; oState = 0; oFlip = false; break;
        case EQ: eHpf.reset(); eLow.reset(); eMid.reset(); eHigh.reset(); break;
        case AMP:
            for (Biquad* b : {&aPreHp, &aPrePk, &aLow, &aToneLo, &aToneHi, &aOs1, &aOs2, &aCabHp, &aCabLp1, &aCabLp2}) b->reset();
            aPrev = 0; aSnap = true; break;
        case CAB: for (Biquad* b : {&cbHp, &cbPk1, &cbPk2, &cbLp1, &cbLp2}) b->reset(); break;
        case ACOUSTIC: for (Biquad* b : {&acHp, &acBody, &acBody2, &acBox, &acAir}) b->reset(); break;
        case PHASER: for (float& z : phZ) z = 0; phFb = 0; phLfo.reset(); break;
        case FLANGER: std::fill(flBuf.begin(), flBuf.end(), 0.f); flW = 0; flLfo.reset(); break;
        case TREM: trLfo.reset(); break;
        case VIB: std::fill(vbBuf.begin(), vbBuf.end(), 0.f); vbW = 0; vbLfo.reset(); break;
        case CHORUS: std::fill(chBuf.begin(), chBuf.end(), 0.f); chW = 0; chLfo.reset(); break;
        case LOFI: lfHold[0] = lfHold[1] = 0; lfCnt[0] = lfCnt[1] = 0; break;
        case DELAY:
            for (auto& b : dBuf) std::fill(b.begin(), b.end(), 0.f);
            dW = 0; dSnap = true; dLp[0] = dLp[1] = 0; dWob.reset(); dFlut.reset(); break;
        case REVERB:
            for (auto& ch : rc) for (Comb& c : ch) { std::fill(c.b.begin(), c.b.end(), 0.f); c.i = 0; c.store = 0; }
            for (auto& ch : ra) for (Allpass& a : ch) { std::fill(a.b.begin(), a.b.end(), 0.f); a.i = 0; }
            break;
    }
}

void FxChain::flush(const std::atomic<float>* params) {
    if (sr <= 0) return;
    for (int s = 0; s < STAGES; s++)
        if (stageOn<std::atomic<float>>(params, s, ldAtomic)) resetStage(s);
}

// ---------------------------------------------------------------- stages (all in place on `w`)

void FxChain::gate(float* w, int m, const float* p) {
    const float thr = dbToLin(p[FxParam::GATE_THRESH_DB]);
    for (int i = 0; i < m; i++) {
        const float x = std::fabs(w[i]);
        gEnv += (x > gEnv ? gAtt : gRel) * (x - gEnv);
        if (gEnv > thr) gHold = gHoldN; else if (gHold > 0) gHold--;
        const float target = (gEnv > thr || gHold > 0) ? 1.f : 0.f;
        gGain += (target > gGain ? gOpen : gClose) * (target - gGain);
        w[i] *= gGain;
    }
}

// Resonant bandpass (TPT state-variable filter) swept 350..2275 Hz. Auto mode: the input's envelope
// moves the centre (louder = brighter); fixed mode: WAH_POS. Coefficients update every 16 samples.
void FxChain::wah(float* w, int m, const float* p) {
    const bool autoMode = p[FxParam::WAH_MODE] < 0.5f;
    const float sens = 2.f + p[FxParam::WAH_SENS] * 18.f, fixedPos = p[FxParam::WAH_POS];
    const float k = 1.f / p[FxParam::WAH_Q];
    const float fsf = static_cast<float>(sr);
    for (int off = 0; off < m; off += 16) {
        const int c = std::min(16, m - off);
        const float tgt = autoMode ? std::min(1.f, wEnv * sens) : fixedPos;
        wPos += 0.2f * (tgt - wPos);
        const float fc = std::min(350.f * std::pow(6.5f, wPos), 0.45f * fsf);
        const float g = std::tan(3.14159265f * fc / fsf);
        const float a1 = 1.f / (1.f + g * (g + k)), a2 = g * a1, a3 = g * a2;
        for (int i = off; i < off + c; i++) {
            const float x = w[i], ax = std::fabs(x);
            wEnv += (ax > wEnv ? wAtt : wRel) * (ax - wEnv);
            const float v3 = x - wIc2;
            const float v1 = a1 * wIc1 + a2 * v3;
            const float v2 = wIc2 + a2 * wIc1 + a3 * v3;
            wIc1 = 2.f * v1 - wIc1;
            wIc2 = 2.f * v2 - wIc2;
            w[i] = v1 * k * 1.6f;  // k * bandpass = unity gain at the centre; +4 dB like a real wah
        }
    }
}

// Feed-forward; detector is a mean-square follower scaled so a sine reads its PEAK level in dBFS.
void FxChain::comp(float* w, int m, const float* p) {
    const float T = p[FxParam::COMP_THRESH_DB], slope = 1.f / p[FxParam::COMP_RATIO] - 1.f;
    const float mkT = dbToLin(p[FxParam::COMP_MAKEUP_DB]);
    constexpr float W = 6.f;  // soft knee width, dB
    if (cSnap) { cMk = mkT; cSnap = false; }
    for (int i = 0; i < m; i++) {
        const float x = w[i];
        cMs += cKms * (x * x - cMs);
        const float lvl = 4.3429448f * std::log(2.f * cMs + 1e-12f);
        const float over = lvl - T;
        float gr = 0.f;
        if (2.f * over > W) gr = slope * over;
        else if (2.f * over > -W) { const float t = over + W * 0.5f; gr = slope * t * t / (2.f * W); }
        cGr += (gr < cGr ? cKa : cKr) * (gr - cGr);  // more reduction = attack
        cMk += cKmk * (mkT - cMk);
        w[i] = x * std::exp(cGr * 0.11512925f) * cMk;
    }
}

void FxChain::boost(float* w, int m, const float* p) {
    const float gT = dbToLin(p[FxParam::BOOST_DB]);
    if (bSnap) { bG = gT; bSnap = false; }
    for (int i = 0; i < m; i++) { bG += aK * (gT - bG); w[i] *= bG; }
}

// Pedals shortcut: no oversampling (the amp has it); the tone lowpass tames most aliasing. Upgrade
// to 2x oversampling if fizz is audible on high-gain pedal settings.

// Tube-screamer voicing: bass cut + 720 Hz hump before a symmetric soft clip, tone = post lowpass.
void FxChain::overdrive(float* w, int m, const float* p) {
    Pedal& s = pOd;
    const double fs = sr;
    if (s.typeC < 0) { s.typeC = 0; s.hp.setHighpass(fs, 100, 0.7071); s.pk.setPeaking(fs, 720, 0.7, 7); }
    const float tone = p[FxParam::OD_TONE];
    if (tone != s.toneC) { s.toneC = tone; s.lp1.setLowpass(fs, 600 + tone * 5400, 0.7071); }
    const float gT = dbToLin(4.f + 34.f * p[FxParam::OD_DRIVE]), lvT = p[FxParam::OD_LEVEL] * 1.4f;
    if (s.snap) { s.g = gT; s.lvl = lvT; s.snap = false; }
    for (int i = 0; i < m; i++) {
        const float x = s.pk.process(s.hp.process(w[i]));
        s.g += aK * (gT - s.g);
        s.lvl += aK * (lvT - s.lvl);
        w[i] = s.lp1.process(fastTanh(x * s.g)) * s.lvl;
    }
}

// Hard-clipping distortion: more gain, cubic (harder knee) clip, steeper tone filter.
void FxChain::distortion(float* w, int m, const float* p) {
    Pedal& s = pDist;
    const double fs = sr;
    if (s.typeC < 0) { s.typeC = 0; s.hp.setHighpass(fs, 120, 0.7071); s.pk.setPeaking(fs, 1200, 0.5, 3); }
    const float tone = p[FxParam::DIST_TONE];
    if (tone != s.toneC) { s.toneC = tone; s.lp1.setLowpass(fs, 800 + tone * 6200, 0.7071); s.lp2.setLowpass(fs, 800 + tone * 6200, 0.7071); }
    const float gT = dbToLin(18.f + 32.f * p[FxParam::DIST_DRIVE]), lvT = p[FxParam::DIST_LEVEL] * 0.9f;
    if (s.snap) { s.g = gT; s.lvl = lvT; s.snap = false; }
    for (int i = 0; i < m; i++) {
        const float x = s.pk.process(s.hp.process(w[i]));
        s.g += aK * (gT - s.g);
        s.lvl += aK * (lvT - s.lvl);
        w[i] = s.lp2.process(s.lp1.process(softClip(x * s.g))) * s.lvl;
    }
}

// Fuzz: 0 silicon (asymmetric, square-ish), 1 germanium (soft, bias-sagging), 2 octave-up (rectified).
void FxChain::fuzz(float* w, int m, const float* p) {
    Pedal& s = pFuzz;
    const double fs = sr;
    const int type = roundInt(p[FxParam::FUZZ_TYPE], 0, 2);
    if (type != s.typeC) {
        s.typeC = type;
        s.hp.setHighpass(fs, 60, 0.7071);
        s.dc.setHighpass(fs, type == 2 ? 150 : 25, 0.7071);
    }
    const float tone = p[FxParam::FUZZ_TONE];
    if (tone != s.toneC) { s.toneC = tone; s.lp1.setLowpass(fs, 1000 + tone * 7000, 0.7071); s.lp2.setLowpass(fs, 1000 + tone * 7000, 0.7071); }
    const float f = p[FxParam::FUZZ_FUZZ];
    const float gT = dbToLin(type == 0 ? 24.f + 36.f * f : type == 1 ? 14.f + 28.f * f : 20.f + 30.f * f);
    const float lvT = p[FxParam::FUZZ_LEVEL] * 0.8f;
    if (s.snap) { s.g = gT; s.lvl = lvT; s.snap = false; }
    const float b0 = fastTanh(0.4f), b1 = fastTanh(0.6f);
    for (int i = 0; i < m; i++) {
        const float x = s.hp.process(w[i]);
        s.g += aK * (gT - s.g);
        s.lvl += aK * (lvT - s.lvl);
        const float u = x * s.g;
        float y;
        if (type == 0) y = fastTanh(4.f * u + 0.4f) - b0;
        else if (type == 1) y = fastTanh(u + 0.6f) - b1;
        else y = fastTanh(2.5f * std::fabs(u));
        w[i] = s.lp2.process(s.lp1.process(s.dc.process(y))) * s.lvl;
    }
}

// Analog-style octave-down: isolate the fundamental, flip-flop on each rising zero crossing (a
// square wave at f/2), scale it by the input envelope and smooth it. Monophonic by nature.
void FxChain::octaver(float* w, int m, const float* p) {
    const float dry = p[FxParam::OCT_DRY], sub = p[FxParam::OCT_SUB];
    for (int i = 0; i < m; i++) {
        const float x = w[i];
        const float y = oTrk2.process(oTrk1.process(x));
        const float a = std::fabs(y);
        oEnv += oEnvK * (a - oEnv);
        oPe = std::max(a, oPe * oDecay);
        const float th = std::max(0.003f, 0.3f * oPe);  // Schmitt hysteresis, relative to the level
        if (oState <= 0 && y > th) { oState = 1; oFlip = !oFlip; }
        else if (oState > 0 && y < -th) oState = -1;
        const float sq = oFlip ? 1.f : -1.f;
        const float s = oSub2.process(oSub1.process(sq * oEnv * 1.5708f));
        w[i] = x * dry + s * sub;
    }
}

namespace {
// Amp voicing tables, index = AMP_TYPE. 0..3 are the original voicings (unchanged); 4..8 are new.
//                                    0     1     2     3     4     5     6     7     8
// type:                          clean  crnch  lead  bass chime plexi hiGn metal jazz
const double kAmpHp[9]  = {60, 120, 180, 30, 100, 120, 140, 180, 70};
const double kAmpPf[9]  = {3000, 900, 1600, 700, 2500, 1400, 1800, 1200, 600};
const double kAmpPg[9]  = {2, 4, 5, 2, 3, 4, 5, 4, 1};
const double kAmpPq[9]  = {1.0, 0.8, 0.9, 0.8, 0.9, 0.8, 0.9, 0.7, 0.8};
const float kAmpGLo[9]  = {0, 10, 20, 0, 6, 12, 24, 30, 0};   // pre-gain range, dB
const float kAmpGHi[9]  = {12, 30, 46, 14, 34, 42, 54, 58, 8};
const double kAmpLp[9]  = {5000, 5000, 5000, 3000, 5500, 4800, 4500, 4000, 3500};
const int kAmpShape[9]  = {0, 1, 2, 3, 1, 1, 2, 3, 0};        // 0 cubic, 1 tanh, 2 biased tanh, 3 tanh*0.8
}  // namespace

void FxChain::amp(float* w, int m, const float* p, bool internalCab) {
    const double fs = sr;
    const int type = roundInt(p[FxParam::AMP_TYPE], 0, 8);
    if (type != aType) {
        aType = type;
        aPreHp.setHighpass(fs, kAmpHp[type], 0.7071);
        aPrePk.setPeaking(fs, kAmpPf[type], kAmpPq[type], kAmpPg[type]);
        aLow.setLowpass(fs, 150, 0.7071);
        aCabHp.setHighpass(fs, type == 3 ? 40 : 80, 0.7071);  // bass keeps its lows
        aCabLp1.setLowpass(fs, kAmpLp[type], 0.7071);  // built-in speaker rolloff: 2 cascaded 2nd-order LPFs
        aCabLp2.setLowpass(fs, kAmpLp[type], 0.7071);
        // Oversampling anti-alias: 4th-order Butterworth at 0.42*fs, run at 2*fs.
        aOs1.setLowpass(2 * fs, 0.42 * fs, 0.5412);
        aOs2.setLowpass(2 * fs, 0.42 * fs, 1.3066);
    }
    const float toneDb = (p[FxParam::AMP_TONE] - 0.5f) * 12.f;  // tilt: -6..+6 dB around 800 Hz
    if (toneDb != aToneC) {
        aToneC = toneDb;
        aToneLo.setLowShelf(fs, 800, -toneDb);
        aToneHi.setHighShelf(fs, 800, toneDb);
    }
    const bool tilt = std::fabs(toneDb) > 0.05f, bass = type == 3;
    const int shape = kAmpShape[type];
    const float d = p[FxParam::AMP_DRIVE];
    const float gT = dbToLin(kAmpGLo[type] + (kAmpGHi[type] - kAmpGLo[type]) * d), lvT = p[FxParam::AMP_LEVEL];
    if (aSnap) { aG = gT; aLvl = lvT; aSnap = false; }
    // shortcut: 2x oversampling uses linear-interpolated upsampling (images are mild; the cab LPF
    // removes most of them) + 4th-order decimation filter. Upgrade to a polyphase half-band if
    // aliasing is audible on high-gain lead.
    const float bias = 0.3f, biasOut = fastTanh(bias);
    for (int i = 0; i < m; i++) {
        float x = aPrePk.process(aPreHp.process(w[i]));
        aG += aK * (gT - aG);
        aLvl += aK * (lvT - aLvl);
        const float low = bass ? aLow.process(x) : 0.f;
        const float xg = x * aG;
        const float mid = 0.5f * (aPrev + xg);
        aPrev = xg;
        float y1, y2;
        switch (shape) {
            case 0: y1 = softClip(mid); y2 = softClip(xg); break;
            case 1: y1 = fastTanh(mid); y2 = fastTanh(xg); break;
            case 2: y1 = fastTanh(mid + bias) - biasOut; y2 = fastTanh(xg + bias) - biasOut; break;
            default: y1 = fastTanh(mid * 0.8f); y2 = fastTanh(xg * 0.8f); break;
        }
        aOs2.process(aOs1.process(y1));  // run the filter on the in-between sample, discard it
        float y = aOs2.process(aOs1.process(y2));
        if (bass) y += 0.5f * low;
        if (tilt) y = aToneHi.process(aToneLo.process(y));
        if (internalCab) y = aCabLp2.process(aCabLp1.process(aCabHp.process(y)));
        w[i] = y * aLvl;
    }
}

// Speaker-cabinet models (biquads): high-pass, two resonances, 4th-order rolloff.
// CAB_TYPE 0 keeps the amp's original built-in rolloff (the pre-v2 sound); 1..4 replace it.
void FxChain::cab(float* w, int m, const float* p) {
    //                    hp   f1    g1   q1   f2    g2   q2   lp
    static const double kCab[4][8] = {
        {100, 2200, 3, 1.2, 180, 2, 1.0, 5500},   // 1: 1x12 open back
        {80, 150, 2, 1.0, 2500, 3, 1.0, 5000},    // 2: 2x12
        {70, 110, 3, 0.9, 2800, 3, 1.1, 4200},    // 3: 4x12 closed
        {35, 90, 3, 0.9, 800, -3, 0.8, 4500},     // 4: bass 8x10
    };
    const int type = roundInt(p[FxParam::CAB_TYPE], 1, 4);
    if (type != cbType) {
        cbType = type;
        const double* c = kCab[type - 1];
        const double fs = sr;
        cbHp.setHighpass(fs, c[0], 0.7071);
        cbPk1.setPeaking(fs, c[1], c[3], c[2]);
        cbPk2.setPeaking(fs, c[4], c[6], c[5]);
        cbLp1.setLowpass(fs, c[7], 0.5412);
        cbLp2.setLowpass(fs, c[7], 1.3066);
    }
    for (int i = 0; i < m; i++)
        w[i] = cbLp2.process(cbLp1.process(cbPk2.process(cbPk1.process(cbHp.process(w[i])))));
}

// Piezo/electric -> acoustic body: low-body resonances, a boxy-mid scoop, and air on top.
void FxChain::acoustic(float* w, int m, const float* p) {
    const double fs = sr;
    const float body = p[FxParam::ACOUSTIC_BODY], bright = p[FxParam::ACOUSTIC_BRIGHT];
    if (body != acBodyC) {
        acBodyC = body;
        acBody.setPeaking(fs, 105, 1.2, 7 * body);
        acBody2.setPeaking(fs, 230, 1.5, 3 * body);
        acBox.setPeaking(fs, 450, 1.0, -4 * body);
    }
    if (bright != acBrightC) { acBrightC = bright; acAir.setHighShelf(fs, 5000, 9 * bright); }
    for (int i = 0; i < m; i++)
        w[i] = acAir.process(acBox.process(acBody2.process(acBody.process(acHp.process(w[i])))));
}

void FxChain::eq(float* w, int m, const float* p) {
    const double fs = sr;
    const float hpf = p[FxParam::HPF_HZ], lo = p[FxParam::EQ_LOW_DB], mid = p[FxParam::EQ_MID_DB],
                hi = p[FxParam::EQ_HIGH_DB];
    if (hpf != eHpfC) { eHpfC = hpf; eHpf.setHighpass(fs, hpf, 0.7071); }
    if (lo != eLowC) { eLowC = lo; eLow.setLowShelf(fs, 120, lo); }
    if (mid != eMidC) { eMidC = mid; eMid.setPeaking(fs, 1000, 0.9, mid); }
    if (hi != eHighC) { eHighC = hi; eHigh.setHighShelf(fs, 6000, hi); }
    const bool uh = hpf > 20.5f, ul = std::fabs(lo) > 0.05f, um = std::fabs(mid) > 0.05f, uH = std::fabs(hi) > 0.05f;
    for (int i = 0; i < m; i++) {
        float x = w[i];
        if (uh) x = eHpf.process(x);
        if (ul) x = eLow.process(x);
        if (um) x = eMid.process(x);
        if (uH) x = eHigh.process(x);
        w[i] = x;
    }
}

// 4-stage allpass phaser, break frequency swept 200..3500 Hz (exponential) by a sine LFO.
void FxChain::phaser(float* w, int m, const float* p) {
    const double ang = 2 * kPi * p[FxParam::PHASER_RATE] / sr;
    const float cs = static_cast<float>(std::cos(ang)), sn = static_cast<float>(std::sin(ang));
    const float depth = p[FxParam::PHASER_DEPTH], fb = p[FxParam::PHASER_FEEDBACK];
    const float fsf = static_cast<float>(sr);
    for (int off = 0; off < m; off += 8) {
        const int c = std::min(8, m - off);
        const float pos = std::min(1.f, std::max(0.f, 0.5f + 0.5f * depth * phLfo.y));
        const float fc = std::min(200.f * std::pow(17.5f, pos), 0.45f * fsf);
        const float g = std::tan(3.14159265f * fc / fsf), a = (g - 1.f) / (g + 1.f);
        for (int i = off; i < off + c; i++) {
            phLfo.step(cs, sn);
            const float x = w[i];
            float v = x + fb * phFb;
            for (float& z : phZ) { const float y = a * v + z; z = v - a * y; v = y; }
            phFb = v;
            w[i] = 0.5f * (x + v);
        }
    }
    phLfo.fix();
}

// Short modulated delay (0.5..6.5 ms) with feedback added to the dry signal.
void FxChain::flanger(float* w, int m, const float* p) {
    const double ang = 2 * kPi * p[FxParam::FLANGER_RATE] / sr;
    const float cs = static_cast<float>(std::cos(ang)), sn = static_cast<float>(std::sin(ang));
    const float depth = p[FxParam::FLANGER_DEPTH], fb = p[FxParam::FLANGER_FEEDBACK], mix = p[FxParam::FLANGER_MIX];
    const int size = static_cast<int>(flBuf.size());
    const float norm = 1.f / (1.f + 0.5f * mix);
    for (int i = 0; i < m; i++) {
        flLfo.step(cs, sn);
        const float d = (0.0005f + (0.5f + 0.5f * flLfo.y) * depth * 0.006f) * sr;
        const float wet = readDelay(flBuf.data(), size, flW, d);
        const float x = w[i];
        flBuf[flW] = x + fb * wet;
        if (++flW >= size) flW = 0;
        w[i] = (x + mix * wet) * norm;
    }
    flLfo.fix();
}

void FxChain::tremolo(float* w, int m, const float* p) {
    const double ang = 2 * kPi * p[FxParam::TREM_RATE] / sr;
    const float cs = static_cast<float>(std::cos(ang)), sn = static_cast<float>(std::sin(ang));
    const float depth = p[FxParam::TREM_DEPTH];
    const bool square = p[FxParam::TREM_SHAPE] > 0.5f;
    for (int i = 0; i < m; i++) {
        trLfo.step(cs, sn);
        float s = trLfo.y;
        if (square) s = fastTanh(4.f * s) * 1.0007f;  // soft-edged square
        w[i] *= 1.f - depth * 0.5f * (1.f - std::min(1.f, std::max(-1.f, s)));  // 1 - depth .. 1
    }
    trLfo.fix();
}

// 100% wet pitch wobble from a modulated 1..5 ms delay.
void FxChain::vibrato(float* w, int m, const float* p) {
    const double ang = 2 * kPi * p[FxParam::VIB_RATE] / sr;
    const float cs = static_cast<float>(std::cos(ang)), sn = static_cast<float>(std::sin(ang));
    const float depth = p[FxParam::VIB_DEPTH];
    const int size = static_cast<int>(vbBuf.size());
    for (int i = 0; i < m; i++) {
        vbLfo.step(cs, sn);
        vbBuf[vbW] = w[i];
        const float d = (0.003f + depth * 0.002f * vbLfo.y) * sr;
        w[i] = readDelay(vbBuf.data(), size, vbW, d);
        if (++vbW >= size) vbW = 0;
    }
    vbLfo.fix();
}

// Two 90-degree-offset LFOs modulate a short delay: L reads with sin, R with cos.
void FxChain::chorus(const float* w, float* L, float* R, int m, const float* p) {
    const float mix = p[FxParam::CHORUS_MIX], depth = p[FxParam::CHORUS_DEPTH];
    const double ang = 2 * kPi * p[FxParam::CHORUS_RATE_HZ] / sr;
    const float cs = static_cast<float>(std::cos(ang)), sn = static_cast<float>(std::sin(ang));
    const float base = 0.013f * sr, swing = depth * 0.007f * sr;
    const int size = static_cast<int>(chBuf.size());
    for (int i = 0; i < m; i++) {
        chBuf[chW] = w[i];
        chLfo.step(cs, sn);
        float out[2];
        const float lfo[2] = {chLfo.y, chLfo.x};
        for (int c = 0; c < 2; c++) {
            float rp = static_cast<float>(chW) - (base + swing * lfo[c]);
            if (rp < 0) rp += size;
            const int i0 = static_cast<int>(rp), i1 = i0 + 1 >= size ? 0 : i0 + 1;
            const float fr = rp - i0;
            out[c] = chBuf[i0] + fr * (chBuf[i1] - chBuf[i0]);
        }
        if (++chW >= size) chW = 0;
        L[i] = w[i] * (1.f - mix) + out[0] * mix;
        R[i] = w[i] * (1.f - mix) + out[1] * mix;
    }
    chLfo.fix();  // keep the phasor on the unit circle
}

// Bit-depth reduction + sample-and-hold decimation (no anti-alias on purpose: that is the sound).
void FxChain::lofi(float* L, float* R, int m, const float* p) {
    const float q = std::pow(2.f, std::round(p[FxParam::LOFI_BITS]) - 1.f);
    const float r = std::max(1.f, p[FxParam::LOFI_RATE_REDUCE]), mix = p[FxParam::LOFI_MIX];
    float* io[2] = {L, R};
    for (int c = 0; c < 2; c++) {
        for (int i = 0; i < m; i++) {
            const float x = io[c][i];
            lfCnt[c] += 1.f;
            if (lfCnt[c] >= r) { lfCnt[c] -= r; lfHold[c] = std::floor(x * q + 0.5f) / q; }
            io[c][i] = x * (1.f - mix) + lfHold[c] * mix;
        }
    }
}

// DELAY_TYPE: 0 digital, 1 tape (filtered, saturated feedback + wow/flutter), 2 ping-pong.
void FxChain::delay(float* L, float* R, int m, const float* p) {
    const int type = roundInt(p[FxParam::DELAY_TYPE], 0, 2);
    const float margin = 0.0012f * sr;  // tape wobble swing
    const float tgt = std::min<float>(p[FxParam::DELAY_MS] * 0.001f * sr, static_cast<float>(dSize - 3) - margin);
    const float fb = p[FxParam::DELAY_FEEDBACK], mix = p[FxParam::DELAY_MIX];
    const float k = onePole(0.010, sr);  // glide time changes so they don't click
    const float lpK = 1.f - std::exp(-6.2831853f * 3000.f / sr);
    const float pf = std::sqrt(fb);
    const double a1 = 2 * kPi * 0.7 / sr, a2 = 2 * kPi * 5.5 / sr;
    const float c1 = static_cast<float>(std::cos(a1)), s1 = static_cast<float>(std::sin(a1));
    const float c2 = static_cast<float>(std::cos(a2)), s2 = static_cast<float>(std::sin(a2));
    if (dSnap) { dCur = tgt; dSnap = false; }
    float* io[2] = {L, R};
    for (int i = 0; i < m; i++) {
        dCur += k * (tgt - dCur);
        float d = dCur;
        if (type == 1) {
            dWob.step(c1, s1); dFlut.step(c2, s2);
            d += 0.0009f * sr * dWob.y + 0.0003f * sr * dFlut.y;
        }
        const int di = static_cast<int>(d);
        const float fr = d - di;
        int r0 = dW - di; if (r0 < 0) r0 += dSize;
        int r1 = r0 - 1;  if (r1 < 0) r1 += dSize;
        const float wl = dBuf[0][r0] + fr * (dBuf[0][r1] - dBuf[0][r0]);
        const float wr = dBuf[1][r0] + fr * (dBuf[1][r1] - dBuf[1][r0]);
        const float dryL = io[0][i], dryR = io[1][i];
        float oL = wl, oR = wr;
        if (type == 2) {  // ping-pong: mono feed on the left, bounces L -> R -> L
            dBuf[0][dW] = 0.5f * (dryL + dryR) + pf * wr;
            dBuf[1][dW] = pf * wl;
        } else if (type == 1) {  // tape: darker each repeat, soft-saturated
            dLp[0] += lpK * (wl - dLp[0]);
            dLp[1] += lpK * (wr - dLp[1]);
            oL = dLp[0]; oR = dLp[1];
            dBuf[0][dW] = dryL + fb * fastTanh(oL * 1.2f) * 0.8333f;
            dBuf[1][dW] = dryR + fb * fastTanh(oR * 1.2f) * 0.8333f;
        } else {
            dBuf[0][dW] = dryL + fb * wl;
            dBuf[1][dW] = dryR + fb * wr;
        }
        io[0][i] = dryL * (1.f - mix) + oL * mix;
        io[1][i] = dryR * (1.f - mix) + oR * mix;
        if (++dW >= dSize) dW = 0;
    }
    dWob.fix(); dFlut.fix();
}

// REVERB_TYPE: 0 room (the original voicing, unchanged), 1 hall (long, dark-ish), 2 plate (bright,
// dense), 3 spring (dark, strongly dispersive allpasses = chirpy "boing"). Same network, new tuning.
void FxChain::reverb(float* L, float* R, int m, const float* p) {
    const int type = roundInt(p[FxParam::REVERB_TYPE], 0, 3);
    const float size = p[FxParam::REVERB_SIZE], mix = p[FxParam::REVERB_MIX];
    float fb, damp, apg, in, wetGain;
    switch (type) {
        case 1: fb = 0.78f + 0.19f * size; damp = 0.20f; apg = 0.50f; in = 0.03f;  wetGain = 3.f;  break;
        case 2: fb = 0.74f + 0.20f * size; damp = 0.08f; apg = 0.65f; in = 0.03f;  wetGain = 3.2f; break;
        case 3: fb = 0.68f + 0.15f * size; damp = 0.55f; apg = 0.78f; in = 0.035f; wetGain = 3.2f; break;
        default: fb = 0.7f + 0.28f * size; damp = 0.3f; apg = 0.5f;  in = 0.03f;  wetGain = 3.f;  break;
    }
    for (int i = 0; i < m; i++) {
        const float x = (L[i] + R[i]) * 0.5f * in;
        float wet[2];
        for (int c = 0; c < 2; c++) {
            float acc = 0;
            for (Comb& cb : rc[c]) {
                const float o = cb.b[cb.i];
                cb.store = o * (1.f - damp) + cb.store * damp;
                cb.b[cb.i] = x + cb.store * fb;
                if (++cb.i >= static_cast<int>(cb.b.size())) cb.i = 0;
                acc += o;
            }
            for (Allpass& ap : ra[c]) {
                const float bo = ap.b[ap.i];
                const float o = bo - acc;
                ap.b[ap.i] = acc + bo * apg;
                if (++ap.i >= static_cast<int>(ap.b.size())) ap.i = 0;
                acc = o;
            }
            wet[c] = acc * wetGain;
        }
        L[i] = L[i] * (1.f - mix) + wet[0] * mix;
        R[i] = R[i] * (1.f - mix) + wet[1] * mix;
    }
}

// ---------------------------------------------------------------- chain

void FxChain::process(const float* in, float* outL, float* outR, int n, const std::atomic<float>* params) {
    float p[FxParam::PARAM_COUNT];
    for (int i = 0; i < FxParam::PARAM_COUNT; i++) p[i] = params[i].load(std::memory_order_relaxed);
    bool on[STAGES];
    bool any = false;
    for (int s = 0; s < STAGES; s++) {
        on[s] = stageOn<float>(p, s, [](const float& f) { return f; });
        if (on[s] && !wasOn[s] && sr > 0) resetStage(s);  // stale memory must not leak back in
        wasOn[s] = on[s];
        any |= on[s];
    }
    if (!any || sr <= 0) {  // bit-transparent mono -> dual mono
        std::memcpy(outL, in, sizeof(float) * n);
        std::memcpy(outR, in, sizeof(float) * n);
        return;
    }
    const float blend = p[FxParam::BLEND];
    for (int off = 0; off < n; off += kBlock) {
        const int m = std::min(kBlock, n - off);
        float* w = work;
        std::memcpy(w, in + off, sizeof(float) * m);
        if (on[GATE]) gate(w, m, p);
        if (on[WAH]) wah(w, m, p);
        if (on[COMP]) comp(w, m, p);
        if (on[BOOST]) boost(w, m, p);
        if (on[OD]) overdrive(w, m, p);
        if (on[DIST]) distortion(w, m, p);
        if (on[FUZZ]) fuzz(w, m, p);
        if (on[OCT]) octaver(w, m, p);
        if (on[AMP]) amp(w, m, p, !on[CAB]);
        if (on[CAB]) cab(w, m, p);
        if (on[ACOUSTIC]) acoustic(w, m, p);
        if (on[EQ]) eq(w, m, p);
        if (on[PHASER]) phaser(w, m, p);
        if (on[FLANGER]) flanger(w, m, p);
        if (on[TREM]) tremolo(w, m, p);
        if (on[VIB]) vibrato(w, m, p);
        float* L = outL + off;
        float* R = outR + off;
        if (on[CHORUS]) chorus(w, L, R, m, p);
        else { std::memcpy(L, w, sizeof(float) * m); std::memcpy(R, w, sizeof(float) * m); }
        if (on[LOFI]) lofi(L, R, m, p);
        if (on[DELAY]) delay(L, R, m, p);
        if (on[REVERB]) reverb(L, R, m, p);
        if (blend < 0.999f) {  // chain-level wet/dry against the untouched input
            const float* d = in + off;
            for (int i = 0; i < m; i++) {
                L[i] = d[i] * (1.f - blend) + L[i] * blend;
                R[i] = d[i] * (1.f - blend) + R[i] * blend;
            }
        }
    }
}
