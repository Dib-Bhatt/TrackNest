// Pure, allocation-free helpers for the engine's clip mixer, loop transport, sample-format
// conversion and take-alignment math. No Android/Oboe dependencies so dspSelfTest can exercise them.
#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>

constexpr int kMaxClips = 64;  // per track

// Soft knee above -3 dBFS instead of a hard clip, so a hot sum saturates gently.
inline float softLimit(float x) {
    constexpr float k = 0.7f;
    const float a = std::fabs(x);
    if (a <= k) return x;
    const float y = k + (1.f - k) * std::tanh((a - k) / (1.f - k));
    return x < 0 ? -y : y;
}

// Master-bus peak limiter (instant attack, ~100 ms release) on interleaved stereo: several loud
// layers summed together get turned down instead of clipping into distortion.
struct MasterLimiter {
    float g = 1.f;
    void process(float* lr, int frames) {
        for (int i = 0; i < frames; i++) {
            float& l = lr[2 * i];
            float& r = lr[2 * i + 1];
            const float pk = std::max(std::fabs(l), std::fabs(r));
            if (pk * g > 0.89f) g = 0.89f / pk; else g += (1.f - g) * 0.0002f;
            l = softLimit(l * g);
            r = softLimit(r * g);
        }
    }
};

// Track pan on the FX chain's stereo output, as mid/side: L' = k0*M + k1*S, R' = k2*M + k3*S.
// Mono content (S = 0) gets equal-power sin/cos panning with unity at centre (no centre dip).
// Stereo content (ping-pong, chorus, reverb width) passes untouched at centre and keeps at least
// half its width when hard-panned, so echoes never vanish from one side.
inline void panCoefs(float pan, float gain, float k[4]) {
    pan = std::min(1.f, std::max(-1.f, pan));
    const float th = (pan + 1.f) * 0.78539816f;  // -1..1 -> 0..pi/2
    const float w = 1.f - 0.5f * std::fabs(pan);
    k[0] = gain * 1.41421356f * std::cos(th);
    k[1] = gain * w;
    k[2] = gain * 1.41421356f * std::sin(th);
    k[3] = -gain * w;
}

// One placed region of a loaded buffer: timeline [start, start+length) plays data[offset ..].
struct ClipRef {
    const float* data = nullptr;
    int64_t start = 0, offset = 0, length = 0;
    int64_t fadeIn = 0, fadeOut = 0;  // frames; 0 = use the mixer's default edge fade
};
struct ClipTable {
    ClipRef c[kMaxClips];
    int n = 0;
};

// Adds every clip's samples that fall inside the timeline window [pos, pos+m) into out[0..m).
// `out` is zeroed first. Each clip has a linear fade of `fade` frames in at its start and out at its
// end (inside the clip bounds: the first sample is silent, full level from `fade` frames in).
// A clip's own fadeIn/fadeOut (frames, > 0) override `fade` for that edge.
// Overlapping clips sum. Returns true when any clip overlaps the window.
inline bool mixClipsInto(const ClipRef* clips, int n, int64_t pos, int m, int fade, float* out) {
    std::memset(out, 0, sizeof(float) * static_cast<size_t>(m));
    bool any = false;
    for (int k = 0; k < n; k++) {
        const ClipRef& c = clips[k];
        const int64_t a = std::max(pos, c.start), b = std::min(pos + m, c.start + c.length);
        if (a >= b || !c.data) continue;
        any = true;
        const float* src = c.data + c.offset;
        const int64_t fi = std::min(c.fadeIn > 0 ? c.fadeIn : fade, c.length);
        const int64_t fo = std::min(c.fadeOut > 0 ? c.fadeOut : fade, c.length);
        const float invIn = fi > 0 ? 1.f / static_cast<float>(fi) : 0.f;
        const float invOut = fo > 0 ? 1.f / static_cast<float>(fo) : 0.f;
        for (int64_t t = a; t < b; t++) {
            const int64_t rel = t - c.start;
            float g = 1.f;
            if (rel < fi) g = std::min(g, static_cast<float>(rel) * invIn);
            if (rel >= c.length - fo) g = std::min(g, static_cast<float>(c.length - 1 - rel) * invOut);
            g = std::max(0.f, g);
            out[t - pos] += src[rel] * g;
        }
    }
    return any;
}

// ---- loop transport -------------------------------------------------------------------------

struct Seg { int64_t pos; int off; int n; };  // timeline start, offset in the callback block, frames
constexpr int kMaxSegs = 16;
constexpr int64_t kMinLoopFrames = 2048;  // shorter loops are ignored (also bounds segments/block)

// Splits one callback block of `n` frames starting at timeline `ph` into contiguous segments,
// wrapping from `le` back to `ls` sample-accurately when `loop` is on. Writes the playhead for the
// next block to *next. If the playhead already sits at/after the loop end it wraps first.
inline int planSegments(int64_t ph, int n, bool loop, int64_t ls, int64_t le, Seg* segs, int64_t* next) {
    if (!loop || ls < 0 || le - ls < kMinLoopFrames) {
        segs[0] = {ph, 0, n};
        *next = ph + n;
        return 1;
    }
    if (ph >= le) ph = ls;
    int k = 0, done = 0;
    while (done < n && k < kMaxSegs) {
        const int take = static_cast<int>(std::min<int64_t>(n - done, le - ph));
        segs[k++] = {ph, done, take};
        done += take;
        ph += take;
        if (ph >= le) ph = ls;
    }
    *next = ph;
    return k;
}

// ---- sample-format conversion (I16 streams) -------------------------------------------------

inline float i16ToFloat(int16_t v) { return static_cast<float>(v) * (1.f / 32768.f); }
inline int16_t floatToI16(float v) {
    // Same 32768 scale as i16ToFloat so int16 -> float -> int16 is lossless.
    const long s = std::lrintf(v * 32768.f);
    return static_cast<int16_t>(std::min(32767L, std::max(-32768L, s)));
}

// ---- take alignment --------------------------------------------------------------------------
//
// Frames to shift a recorded take EARLIER so it lines up with what the player was hearing.
//
//   W0  output-stream frame index of the first output frame of the first captured callback
//   R0  input-stream frame index of the first captured input frame
//   ph0 timeline frame written as output frame W0 (the playhead at that callback)
//   (posOut, tOut): an output timestamp: frame posOut is being presented (heard) at time tOut (ns)
//   (posIn,  tIn):  an input timestamp:  frame posIn was captured at time tIn (ns)
//
// The first input frame was captured at   Tc = tIn + (R0 - posIn) / rate.
// At Tc the output stream was presenting  Pout = posOut + (Tc - tOut) * rate
//                                              = posOut + (tIn - tOut) * rate + (R0 - posIn).
// Output frame W0 carries timeline ph0, so the timeline frame audible at Tc is  ph0 + (Pout - W0).
// The take's first sample belongs at that timeline frame, i.e. ph0 - compensation, with
//   compensation = ph0 - (ph0 + Pout - W0) = W0 - Pout.
// Only frame counters and the (short) difference between the two timestamp times enter, so clock
// drift and how stale the timestamps are do not matter.
struct StreamTs { int64_t pos = 0; int64_t timeNs = 0; };
inline double takeCompensationFrames(int64_t W0, int64_t R0, const StreamTs& out, const StreamTs& in, int rate) {
    const double dtFrames = static_cast<double>(in.timeNs - out.timeNs) * 1e-9 * rate;
    const double pOut = static_cast<double>(out.pos) + dtFrames + static_cast<double>(R0 - in.pos);
    return static_cast<double>(W0) - pOut;
}
