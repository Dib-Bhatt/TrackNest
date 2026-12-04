#include "Dsp.h"

#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstring>

#include "Fx.h"
#include "Mix.h"

#ifdef __ANDROID__
#include <android/log.h>
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "TrackNest", __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "TrackNest", __VA_ARGS__)
#else
#define LOGE(...) (fprintf(stderr, __VA_ARGS__), fputc('\n', stderr))
#define LOGI(...) (fprintf(stderr, __VA_ARGS__), fputc('\n', stderr))
#endif

namespace {
constexpr double kPi = 3.14159265358979323846;

bool fail(const char* what) {
    LOGE("dspSelfTest FAILED: %s", what);
    return false;
}
double peakOf(const std::vector<float>& v, size_t from) {
    double p = 0;
    for (size_t i = from; i < v.size(); i++) p = std::max(p, double(std::fabs(v[i])));
    return p;
}

// A parameter block initialised to the engine defaults.
struct Params {
    std::atomic<float> a[FxParam::PARAM_COUNT];
    Params() { fxDefaults(a); }
    void set(int id, float v) { a[id].store(v); }
};

struct Rng {
    uint32_t s;
    explicit Rng(uint32_t seed) : s(seed) {}
    float next() {  // [-1, 1)
        s = s * 1664525u + 1013904223u;
        return int(s >> 8) / float(1 << 23) - 1.f;
    }
};

std::vector<float> sine(double hz, float amp, int n, int rate) {
    std::vector<float> x(n);
    for (int i = 0; i < n; i++) x[i] = amp * float(std::sin(2 * kPi * hz * i / rate));
    return x;
}
std::vector<float> noise(float amp, int n, uint32_t seed) {
    Rng r(seed);
    std::vector<float> x(n);
    for (float& v : x) v = amp * r.next();
    return x;
}

// Runs a mono signal through a chain in 240-frame blocks (not a multiple of the internal 256).
void runChain(FxChain& c, Params& p, const std::vector<float>& x, std::vector<float>& l, std::vector<float>& r) {
    const int n = static_cast<int>(x.size());
    l.assign(n, 0.f);
    r.assign(n, 0.f);
    for (int off = 0; off < n; off += 240) {
        const int m = std::min(240, n - off);
        c.process(x.data() + off, l.data() + off, r.data() + off, m, p.a);
    }
}

double rms(const float* x, int n) {
    double s = 0;
    for (int i = 0; i < n; i++) s += double(x[i]) * x[i];
    return std::sqrt(s / std::max(1, n));
}
// Amplitude of a sinusoid at `hz` (Goertzel).
double goertzelAmp(const float* x, int n, double hz, int rate) {
    const double w = 2 * kPi * hz / rate, coeff = 2 * std::cos(w);
    double s1 = 0, s2 = 0;
    for (int i = 0; i < n; i++) { const double s0 = x[i] + coeff * s1 - s2; s2 = s1; s1 = s0; }
    const double pw = s1 * s1 + s2 * s2 - coeff * s1 * s2;
    return 2.0 * std::sqrt(std::max(0.0, pw)) / n;
}
// Power-weighted mean frequency over log-spaced probes (100 Hz .. 6 kHz).
double centroid(const float* x, int n, int rate) {
    double num = 0, den = 0;
    for (int k = 0; k < 40; k++) {
        const double f = 100.0 * std::pow(60.0, k / 39.0), a = goertzelAmp(x, n, f, rate);
        num += f * a * a;
        den += a * a;
    }
    return den > 0 ? num / den : 0;
}
bool finiteBounded(const std::vector<float>& v, float bound) {
    for (float s : v) if (!(std::fabs(s) <= bound)) return false;  // also rejects NaN
    return true;
}

// Each new module (and each type/mode of it) must stay finite and bounded on noise and on a sine.
bool moduleSanity() {
    using namespace FxParam;
    const int rate = 48000, n = rate;
    struct M { const char* name; std::vector<std::pair<int, float>> set; };
    const std::vector<M> mods = {
        {"wah auto", {{WAH_ON, 1}, {WAH_MODE, 0}}},
        {"wah fixed", {{WAH_ON, 1}, {WAH_MODE, 1}, {WAH_POS, 0.8f}, {WAH_Q, 12}}},
        {"boost", {{BOOST_ON, 1}, {BOOST_DB, 24}}},
        {"overdrive", {{OD_ON, 1}, {OD_DRIVE, 1}}},
        {"distortion", {{DIST_ON, 1}, {DIST_DRIVE, 1}}},
        {"fuzz silicon", {{FUZZ_ON, 1}, {FUZZ_TYPE, 0}, {FUZZ_FUZZ, 1}}},
        {"fuzz germanium", {{FUZZ_ON, 1}, {FUZZ_TYPE, 1}, {FUZZ_FUZZ, 1}}},
        {"fuzz octave", {{FUZZ_ON, 1}, {FUZZ_TYPE, 2}, {FUZZ_FUZZ, 1}}},
        {"octaver", {{OCT_ON, 1}, {OCT_SUB, 1}, {OCT_DRY, 1}}},
        {"cab 1x12", {{AMP_ON, 1}, {CAB_TYPE, 1}}},
        {"cab 2x12", {{AMP_ON, 1}, {CAB_TYPE, 2}}},
        {"cab 4x12", {{AMP_ON, 1}, {CAB_TYPE, 3}}},
        {"cab bass", {{AMP_ON, 1}, {CAB_TYPE, 4}, {AMP_TYPE, 3}}},
        {"amp chime", {{AMP_ON, 1}, {AMP_TYPE, 4}, {AMP_DRIVE, 1}}},
        {"amp plexi", {{AMP_ON, 1}, {AMP_TYPE, 5}, {AMP_DRIVE, 1}}},
        {"amp hi-gain", {{AMP_ON, 1}, {AMP_TYPE, 6}, {AMP_DRIVE, 1}}},
        {"amp metal", {{AMP_ON, 1}, {AMP_TYPE, 7}, {AMP_DRIVE, 1}}},
        {"amp jazz", {{AMP_ON, 1}, {AMP_TYPE, 8}, {AMP_DRIVE, 1}}},
        {"acoustic", {{ACOUSTIC_ON, 1}, {ACOUSTIC_BODY, 1}, {ACOUSTIC_BRIGHT, 1}}},
        {"phaser", {{PHASER_ON, 1}, {PHASER_FEEDBACK, 0.9f}, {PHASER_DEPTH, 1}}},
        {"flanger", {{FLANGER_ON, 1}, {FLANGER_FEEDBACK, 0.9f}, {FLANGER_DEPTH, 1}, {FLANGER_MIX, 1}}},
        {"flanger neg fb", {{FLANGER_ON, 1}, {FLANGER_FEEDBACK, -0.9f}, {FLANGER_MIX, 1}}},
        {"tremolo sine", {{TREM_ON, 1}, {TREM_DEPTH, 1}}},
        {"tremolo square", {{TREM_ON, 1}, {TREM_DEPTH, 1}, {TREM_SHAPE, 1}}},
        {"vibrato", {{VIB_ON, 1}, {VIB_DEPTH, 1}}},
        {"lo-fi", {{LOFI_ON, 1}, {LOFI_BITS, 4}, {LOFI_RATE_REDUCE, 32}}},
        {"delay digital", {{DELAY_ON, 1}, {DELAY_TYPE, 0}, {DELAY_FEEDBACK, 0.9f}, {DELAY_MIX, 1}, {DELAY_MS, 50}}},
        {"delay tape", {{DELAY_ON, 1}, {DELAY_TYPE, 1}, {DELAY_FEEDBACK, 0.9f}, {DELAY_MIX, 1}, {DELAY_MS, 50}}},
        {"delay ping-pong", {{DELAY_ON, 1}, {DELAY_TYPE, 2}, {DELAY_FEEDBACK, 0.9f}, {DELAY_MIX, 1}, {DELAY_MS, 50}}},
        {"reverb room", {{REVERB_ON, 1}, {REVERB_TYPE, 0}, {REVERB_SIZE, 1}, {REVERB_MIX, 1}}},
        {"reverb hall", {{REVERB_ON, 1}, {REVERB_TYPE, 1}, {REVERB_SIZE, 1}, {REVERB_MIX, 1}}},
        {"reverb plate", {{REVERB_ON, 1}, {REVERB_TYPE, 2}, {REVERB_SIZE, 1}, {REVERB_MIX, 1}}},
        {"reverb spring", {{REVERB_ON, 1}, {REVERB_TYPE, 3}, {REVERB_SIZE, 1}, {REVERB_MIX, 1}}},
    };
    for (const M& m : mods) {
        for (int sig = 0; sig < 2; sig++) {
            FxChain c; c.prepare(rate);
            Params p;
            for (auto& kv : m.set) p.set(kv.first, fxClamp(kv.first, kv.second));
            std::vector<float> l, r;
            runChain(c, p, sig ? sine(440, 0.5f, n, rate) : noise(0.3f, n, 99 + sig), l, r);
            if (!finiteBounded(l, 60.f) || !finiteBounded(r, 60.f)) {
                LOGE("module '%s' (%s): non-finite or > 60", m.name, sig ? "sine" : "noise");
                return fail("module output not bounded / NaN");
            }
            if (rms(l.data() + n / 2, n / 2) < 1e-6) {
                LOGE("module '%s' (%s): output silent", m.name, sig ? "sine" : "noise");
                return fail("module produced silence");
            }
        }
    }
    return true;
}

bool moduleBehaviour() {
    using namespace FxParam;
    const int rate = 48000;
    std::vector<float> l, r;
    {  // parameter table sanity
        for (int i = 0; i < PARAM_COUNT; i++) {
            const FxParamInfo& f = fxInfo(i);
            if (!(f.lo < f.hi) || f.def < f.lo || f.def > f.hi) return fail("param table: default outside range");
        }
    }
    {  // tremolo at depth 1 modulates 20 ms block RMS by far more than 20%
        FxChain c; c.prepare(rate);
        Params p; p.set(TREM_ON, 1); p.set(TREM_RATE, 5); p.set(TREM_DEPTH, 1);
        runChain(c, p, sine(1000, 0.5f, rate, rate), l, r);
        double lo = 1e9, hi = 0;
        for (int off = 0; off + 960 <= rate; off += 960) {
            const double v = rms(l.data() + off, 960);
            lo = std::min(lo, v); hi = std::max(hi, v);
        }
        if ((hi - lo) / hi < 0.2) return fail("tremolo does not modulate the level");
    }
    {  // octaver: a 220 Hz sine gains strong energy at 110 Hz (and the dry-only path has none)
        FxChain c; c.prepare(rate);
        Params p; p.set(OCT_ON, 1); p.set(OCT_SUB, 1); p.set(OCT_DRY, 0);
        runChain(c, p, sine(220, 0.5f, 2 * rate, rate), l, r);
        const double a110 = goertzelAmp(l.data() + rate, rate, 110, rate), a220 = goertzelAmp(l.data() + rate, rate, 220, rate);
        if (a110 < 0.2 || a110 < 2 * a220) { LOGE("octaver a110=%.3f a220=%.3f", a110, a220); return fail("octaver has no energy at f/2"); }
        FxChain c2; c2.prepare(rate);
        Params q; q.set(OCT_ON, 1); q.set(OCT_SUB, 0); q.set(OCT_DRY, 1);
        runChain(c2, q, sine(220, 0.5f, 2 * rate, rate), l, r);
        if (goertzelAmp(l.data() + rate, rate, 110, rate) > 0.02) return fail("octaver dry path leaks f/2");
    }
    {  // auto-wah: a louder input sweeps the filter up -> higher spectral centroid
        double cen[2];
        const float amps[2] = {0.02f, 0.4f};
        for (int k = 0; k < 2; k++) {
            FxChain c; c.prepare(rate);
            Params p; p.set(WAH_ON, 1); p.set(WAH_MODE, 0); p.set(WAH_SENS, 0.5f);
            runChain(c, p, noise(amps[k], rate, 5), l, r);
            cen[k] = centroid(l.data() + rate / 2, rate / 2, rate);
        }
        if (!(cen[1] > 1.8 * cen[0])) { LOGE("wah centroid quiet=%.0f loud=%.0f", cen[0], cen[1]); return fail("auto-wah does not follow level"); }
    }
    {  // boost +12 dB ~ x3.98
        FxChain c; c.prepare(rate);
        Params p; p.set(BOOST_ON, 1); p.set(BOOST_DB, 12);
        runChain(c, p, sine(500, 0.1f, rate, rate), l, r);
        const double g = rms(l.data() + rate / 2, rate / 2) / rms(sine(500, 0.1f, rate / 2, rate).data(), rate / 2);
        if (g < 3.5 || g > 4.5) return fail("boost gain off");
    }
    {  // BLEND = 0 returns the untouched input even with modules on; transparent with all off
        FxChain c; c.prepare(rate);
        Params p; p.set(OD_ON, 1); p.set(DELAY_ON, 1); p.set(REVERB_ON, 1); p.set(BLEND, 0);
        std::vector<float> x = noise(0.3f, 4800, 3);
        runChain(c, p, x, l, r);
        for (size_t i = 0; i < x.size(); i++)
            if (std::fabs(l[i] - x[i]) > 1e-6f || std::fabs(r[i] - x[i]) > 1e-6f) return fail("blend 0 is not dry");
        FxChain c2; c2.prepare(rate);
        Params q;
        runChain(c2, q, x, l, r);
        if (std::memcmp(x.data(), l.data(), x.size() * 4)) return fail("chain not transparent when everything is off");
    }
    return true;
}

bool conversionTest() {
    for (int v = -32768; v <= 32767; v++)  // int16 -> float -> int16 is lossless
        if (floatToI16(i16ToFloat(static_cast<int16_t>(v))) != v) return fail("i16 round trip");
    for (float f = -1.f; f <= 1.f; f += 0.00037f)  // float -> int16 -> float within one LSB
        if (std::fabs(i16ToFloat(floatToI16(f)) - f) > 1.f / 32767.f) return fail("float round trip");
    if (floatToI16(5.f) != 32767 || floatToI16(-5.f) != -32768) return fail("i16 clamp");
    {
        MasterLimiter lim;
        float lr[512];
        for (int i = 0; i < 512; i++) lr[i] = (i & 2) ? -4.f : 4.f;  // 12 dB over full scale
        lim.process(lr, 256);
        for (float v : lr) if (!(std::fabs(v) <= 1.f)) return fail("master limiter overshoot");
        if (softLimit(0.5f) != 0.5f) return fail("soft limit below knee");
    }
    return true;
}

bool clipTest() {
    const int fade = 144;  // 3 ms @ 48 kHz
    std::vector<float> A(5000), B(2000, 2.f);
    for (size_t i = 0; i < A.size(); i++) A[i] = float(i);
    ClipRef clips[2] = {{A.data(), 1000, 10, 2000}, {B.data(), 2500, 0, 1000}};
    auto gain = [&](int64_t rel, int64_t len) {
        double g = std::min<double>({1.0, double(rel) / fade, double(len - 1 - rel) / fade});
        return std::max(0.0, g);
    };
    auto expected = [&](int64_t t) {
        double v = 0;
        if (t >= 1000 && t < 3000) v += (10 + (t - 1000)) * gain(t - 1000, 2000);
        if (t >= 2500 && t < 3500) v += 2.0 * gain(t - 2500, 1000);
        return v;
    };
    std::vector<float> got(3000, 0.f), blk(97);
    for (int64_t pos = 900; pos < 3900; pos += 97) {  // odd block size straddles every boundary
        const int m = static_cast<int>(std::min<int64_t>(97, 3900 - pos));
        mixClipsInto(clips, 2, pos, m, fade, blk.data());
        for (int i = 0; i < m; i++) got[pos - 900 + i] = blk[i];
    }
    for (int64_t t = 900; t < 3900; t++)
        if (std::fabs(got[t - 900] - expected(t)) > 0.02) { LOGE("clip mix mismatch at %lld", (long long)t); return fail("clip mixing"); }
    if (got[1000 - 900] != 0.f) return fail("clip fade-in must start at silence");
    if (std::fabs(got[1000 + fade - 900] - (10 + fade)) > 1e-3) return fail("clip full level after the fade");
    if (std::fabs(got[2999 - 900] - 2.f) > 1e-3) return fail("clip A fade-out must end at silence (B alone remains)");
    if (std::fabs(got[2700 - 900] - ((10 + 1700) + 2.0)) > 0.02) return fail("overlapping clips must sum");
    if (mixClipsInto(clips, 2, 3600, 97, fade, blk.data())) return fail("mixClipsInto reports overlap outside clips");
    // Per-clip fades: 1000-frame fade-in, 500-frame fade-out on a constant signal.
    std::vector<float> ones(4000, 1.f), fo(4000);
    ClipRef fc[1] = {{ones.data(), 100, 0, 3000, 1000, 500}};
    mixClipsInto(fc, 1, 0, 4000, fade, fo.data());
    if (fo[100] != 0.f || std::fabs(fo[600] - 0.5f) > 1e-3f || std::fabs(fo[1100] - 1.f) > 1e-3f) return fail("custom fade-in");
    if (std::fabs(fo[2849] - 0.5f) > 2e-3f || fo[3099] != 0.f || fo[3100] != 0.f) return fail("custom fade-out");
    if (std::fabs(fo[2000] - 1.f) > 1e-6f) return fail("custom fade middle");
    return true;
}

bool loopTest() {
    const int64_t ls = 5000, le = 12345;
    int64_t ph = 0;
    int64_t prev = -1;
    const int sizes[] = {96, 240, 480, 1000, 777, 96};
    for (int b = 0; b < 4000; b++) {
        const int n = sizes[b % 6];
        Seg segs[kMaxSegs];
        int64_t next;
        const int k = planSegments(ph, n, true, ls, le, segs, &next);
        int sum = 0;
        for (int s = 0; s < k; s++) {
            if (segs[s].off != sum || segs[s].n <= 0) return fail("loop plan: segment offsets");
            if (prev >= 0) {
                const bool contiguous = segs[s].pos == prev + 1 || (prev + 1 == le && segs[s].pos == ls);
                if (!contiguous) { LOGE("loop jump %lld -> %lld", (long long)prev, (long long)segs[s].pos); return fail("loop plan: playhead jump"); }
            }
            if (segs[s].pos + segs[s].n > le) return fail("loop plan: ran past loop end");
            prev = segs[s].pos + segs[s].n - 1;
            sum += segs[s].n;
        }
        if (sum != n) return fail("loop plan: frame count");
        ph = next;
    }
    Seg s1[kMaxSegs];
    int64_t nx;
    if (planSegments(le + 50, 100, true, ls, le, s1, &nx) != 1 || s1[0].pos != ls || nx != ls + 100) return fail("loop plan: playhead past end");
    if (planSegments(7, 100, false, ls, le, s1, &nx) != 1 || nx != 107) return fail("loop plan: loop off");
    if (planSegments(le - 10, 100, true, ls, ls + 100, s1, &nx) != 1 || nx != le - 10 + 100) return fail("loop plan: tiny loop must be ignored");
    return true;
}

bool compensationTest() {
    // Synthetic device: 10 ms output latency, 5 ms input latency, 96-frame callbacks @ 48 kHz.
    const int rate = 48000, n = 96, lo = 480, li = 240;
    const double T0 = 1.0;                    // callback time (s)
    const int64_t W0 = 96000, R0 = 50000;     // stream indices of that callback's first frames
    const double Tc = T0 - double(li + n) / rate;  // first input frame was captured this long before
    auto presented = [&](double t) { return W0 + int64_t(std::llround((t - T0) * rate)) - lo; };
    auto captured = [&](double t) { return R0 + int64_t(std::llround((t - Tc) * rate)); };
    const double t1 = T0 + 0.5, t2 = T0 + 0.5003;
    StreamTs out{presented(t1), int64_t(t1 * 1e9)}, in{captured(t2), int64_t(t2 * 1e9)};
    const double comp = takeCompensationFrames(W0, R0, out, in, rate);
    if (std::fabs(comp - (lo + li + n)) > 1.0) { LOGE("compensation %.2f expected %d", comp, lo + li + n); return fail("take compensation math"); }
    return true;
}

// 16 tracks + the live-input chain with a heavy preset, 1 s of audio in 96-frame callbacks.
bool benchmark() {
    using namespace FxParam;
    const int rate = 48000, blk = 96, blocks = rate / blk, chains = 17;
    std::vector<FxChain> fx(chains);
    std::vector<Params> prm(chains);
    std::vector<std::vector<float>> in(chains);
    for (int i = 0; i < chains; i++) {
        fx[i].prepare(rate);
        Params& p = prm[i];
        p.set(GATE_ON, 1); p.set(WAH_ON, 1); p.set(COMP_ON, 1); p.set(OD_ON, 1);
        p.set(AMP_ON, 1); p.set(AMP_TYPE, 6); p.set(AMP_DRIVE, 0.8f); p.set(CAB_TYPE, 3);
        p.set(EQ_ON, 1); p.set(EQ_LOW_DB, 3); p.set(EQ_MID_DB, -2); p.set(EQ_HIGH_DB, 2); p.set(HPF_HZ, 80);
        p.set(PHASER_ON, 1); p.set(CHORUS_ON, 1);
        p.set(DELAY_ON, 1); p.set(DELAY_TYPE, 1); p.set(REVERB_ON, 1); p.set(REVERB_TYPE, 1);
        std::vector<float> a = sine(110.0 * (1 + i % 5), 0.3f, rate, rate), b = noise(0.05f, rate, 11 + i);
        for (int k = 0; k < rate; k++) a[k] += b[k];
        in[i] = std::move(a);
    }
    std::vector<float> l(blk), r(blk);
    double total = 0, worst = 0;
    for (int b = -50; b < blocks; b++) {  // 50 untimed warm-up blocks
        const int off = ((b + 50) % blocks) * blk;
        const auto t0 = std::chrono::steady_clock::now();
        for (int c = 0; c < chains; c++) fx[c].process(in[c].data() + off, l.data(), r.data(), blk, prm[c].a);
        const double us = std::chrono::duration<double, std::micro>(std::chrono::steady_clock::now() - t0).count();
        if (b >= 0) { total += us; worst = std::max(worst, us); }
    }
    const double avg = total / blocks, budget = 1e6 * blk / rate;  // 2000 us
    LOGI("bench: 17 heavy chains, %d-frame blocks: avg %.0f us (%.0f%% of %.0f us), worst %.0f us (%.0f%%)",
         blk, avg, 100 * avg / budget, budget, worst, 100 * worst / budget);
    if (avg > 0.5 * budget) return fail("benchmark: average block time over 50% of the burst");
    return true;
}

bool fxTests() {
    const int rate = 48000;

    {  // biquad lowpass: 1 kHz corner must crush 10 kHz (>20 dB)
        Biquad lp;
        lp.setLowpass(rate, 1000, 0.7071);
        std::vector<float> y(rate / 4);
        for (size_t i = 0; i < y.size(); i++) y[i] = lp.process(float(std::sin(2 * kPi * 10000 * i / rate)));
        double db = 20 * std::log10(peakOf(y, y.size() / 2) + 1e-12);
        if (db > -20) return fail("lowpass 10 kHz attenuation < 20 dB");
    }
    {  // compressor: -6 dBFS sine, thr -18, ratio 4 -> expect -6 - 12*(1-1/4) = -15 dBFS
        FxChain c; c.prepare(rate);
        Params p;
        p.set(FxParam::COMP_ON, 1); p.set(FxParam::COMP_THRESH_DB, -18); p.set(FxParam::COMP_RATIO, 4);
        const int n = rate;
        std::vector<float> x = sine(1000, 0.5f, n, rate), l, r;
        runChain(c, p, x, l, r);
        double db = 20 * std::log10(peakOf(l, n * 3 / 4));
        if (std::fabs(db - -15.0) > 2.0) return fail("compressor output level off by > 2 dB");
    }
    for (float hz : {110.f, 440.f}) {  // YIN
        std::vector<float> x = sine(hz, 0.5f, 2048, rate);
        float got = yinPitch(x.data(), 2048, rate);
        if (std::fabs(got - hz) > hz * 0.01f) return fail(hz < 200 ? "YIN 110 Hz" : "YIN 440 Hz");
    }
    {  // everything off: bit-transparent mono -> stereo
        FxChain c; c.prepare(rate);
        Params p;
        const int n = 1000;
        std::vector<float> x(n), l(n), r(n);
        Rng g(7);
        for (float& v : x) v = g.next();
        c.process(x.data(), l.data(), r.data(), n, p.a);
        if (std::memcmp(x.data(), l.data(), n * 4) || std::memcmp(x.data(), r.data(), n * 4))
            return fail("empty FxChain is not bit-transparent");
    }
    {  // delay: mix 1, fb 0 -> impulse comes out exactly D samples later (D = 100 ms)
        FxChain c; c.prepare(rate);
        Params p;
        p.set(FxParam::DELAY_ON, 1); p.set(FxParam::DELAY_MS, 100);
        p.set(FxParam::DELAY_FEEDBACK, 0); p.set(FxParam::DELAY_MIX, 1);
        const int n = 6000, D = 4800;
        std::vector<float> x(n, 0.f), l(n), r(n);
        x[0] = 1.f;
        for (int off = 0; off < n; off += 300) c.process(x.data() + off, l.data() + off, r.data() + off, 300, p.a);
        for (int i = 0; i < n; i++) {
            float want = i == D ? 1.f : 0.f;
            if (std::fabs(l[i] - want) > 1e-5f || std::fabs(r[i] - want) > 1e-5f) return fail("delay impulse position");
        }
    }
    {  // pan: equal-power with unity centre for mono, untouched stereo at centre, ping-pong survives hard pan
        float k[4];
        auto out = [&](float l, float r, float& ol, float& orr) {
            const float M = 0.5f * (l + r), S = 0.5f * (l - r);
            ol = k[0] * M + k[1] * S; orr = k[2] * M + k[3] * S;
        };
        float ol, orr;
        panCoefs(0.f, 1.f, k); out(1.f, 1.f, ol, orr);
        if (std::fabs(ol - 1.f) > 1e-5f || std::fabs(orr - 1.f) > 1e-5f) return fail("pan centre mono not unity");
        out(0.3f, -0.7f, ol, orr);
        if (std::fabs(ol - 0.3f) > 1e-5f || std::fabs(orr + 0.7f) > 1e-5f) return fail("pan centre changes stereo");
        panCoefs(1.f, 1.f, k); out(1.f, 1.f, ol, orr);
        if (std::fabs(ol) > 1e-5f || std::fabs(orr - 1.41421356f) > 1e-4f) return fail("pan hard right mono");
        for (float pp : {-0.6f, 0.25f, 0.9f}) {  // equal power for mono at any position
            panCoefs(pp, 1.f, k); out(1.f, 1.f, ol, orr);
            if (std::fabs(ol * ol + orr * orr - 2.f) > 1e-4f) return fail("pan not equal-power");
        }
        // Ping-pong delay hard right: the left-channel echoes must still be audible on the left.
        FxChain c; c.prepare(rate);
        Params p;
        p.set(FxParam::DELAY_ON, 1); p.set(FxParam::DELAY_TYPE, 2); p.set(FxParam::DELAY_MS, 100);
        p.set(FxParam::DELAY_FEEDBACK, 0.5f); p.set(FxParam::DELAY_MIX, 1);
        const int n = 24000;
        std::vector<float> x(n, 0.f), l(n), r(n);
        x[0] = 1.f;
        for (int off = 0; off < n; off += 300) c.process(x.data() + off, l.data() + off, r.data() + off, 300, p.a);
        panCoefs(1.f, 1.f, k);
        float leftE = 0.f;
        for (int i = 0; i < n; i++) { out(l[i], r[i], ol, orr); leftE += ol * ol; }
        if (leftE < 0.05f) return fail("hard pan silences ping-pong echoes");
    }
    return moduleSanity() && moduleBehaviour() && conversionTest() && clipTest() && loopTest() &&
           compensationTest() && benchmark();
}
}  // namespace

bool dspSelfTest() {
    if (!fxTests()) return false;
    const int rate = 48000, n = 48000;
    std::vector<float> click = makeClick(rate);
    uint32_t seed = 12345;
    auto noiseSample = [&seed]() {  // deterministic LCG noise in [-0.02, 0.02]
        seed = seed * 1664525u + 1013904223u;
        return (static_cast<int>(seed >> 8) / float(1 << 23) - 1.0f) * 0.02f;
    };

    for (int delay : {0, 1234, 40000}) {
        std::vector<float> x(n);
        for (float& v : x) v = noiseSample();
        for (size_t j = 0; j < click.size(); j++) x[delay + j] += click[j] * 0.5f;
        int got = findClickOffset(x.data(), n, click.data(), static_cast<int>(click.size()));
        if (got < delay - 1 || got > delay + 1) return fail("click offset");
    }

    std::vector<float> quiet(n);  // noise only: must report "no clear peak"
    for (float& v : quiet) v = noiseSample();
    if (findClickOffset(quiet.data(), n, click.data(), static_cast<int>(click.size())) != -1) return fail("click false positive");
    LOGI("dspSelfTest passed");
    return true;
}
