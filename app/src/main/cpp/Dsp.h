// Pure DSP helpers (no Android/Oboe dependencies) so they can be tested off-device.
#pragma once

#include <algorithm>
#include <cmath>
#include <vector>

// 2 ms, 1 kHz sine burst at 0.8 amplitude, Hann-tapered to keep correlation sidelobes low.
inline std::vector<float> makeClick(int sampleRate) {
    const int len = std::max(8, sampleRate * 2 / 1000);
    const double kPi = 3.14159265358979323846;
    std::vector<float> c(len);
    for (int i = 0; i < len; i++) {
        double w = 0.5 - 0.5 * std::cos(2.0 * kPi * i / (len - 1));
        c[i] = static_cast<float>(0.8 * w * std::sin(2.0 * kPi * 1000.0 * i / sampleRate));
    }
    return c;
}

// Finds where `click` (length m) starts inside `x` (length n) using normalized cross-correlation.
// Returns the start index, or -1 when there is no clear peak (peak < 5x median |x|, or weak match).
// Not real-time safe (allocates); call from a worker thread. Cost O(n*m).
inline int findClickOffset(const float* x, int n, const float* c, int m) {
    if (m <= 0 || n < m) return -1;
    double cn = 0, e = 0;
    for (int j = 0; j < m; j++) { cn += double(c[j]) * c[j]; e += double(x[j]) * x[j]; }

    double best = 0;
    int bestLag = -1;
    for (int k = 0;; k++) {
        double dot = 0;
        for (int j = 0; j < m; j++) dot += double(x[k + j]) * c[j];
        // abs() so a polarity-inverted loopback still matches
        double ncc = std::fabs(dot) / (std::sqrt(e * cn) + 1e-12);
        if (ncc > best) { best = ncc; bestLag = k; }
        if (k + m >= n) break;
        e += double(x[k + m]) * x[k + m] - double(x[k]) * x[k];  // sliding window energy
        if (e < 0) e = 0;
    }
    if (bestLag < 0 || best < 0.3) return -1;

    std::vector<float> a(x, x + n);
    for (float& v : a) v = std::fabs(v);
    float peak = *std::max_element(a.begin() + bestLag, a.begin() + bestLag + m);
    std::nth_element(a.begin(), a.begin() + n / 2, a.end());
    float median = a[n / 2];
    if (peak < 1e-4f || peak < 5.0f * median) return -1;
    return bestLag;
}

// YIN pitch detector (de Cheveigne & Kawahara 2002): difference function, cumulative mean
// normalisation, absolute threshold 0.15, parabolic interpolation. Range 30..1200 Hz.
// Returns Hz, or 0 when there is no clear pitch. Allocates; call from a non-realtime thread.
// With n = 2048 the integration window is only n - tauMax (>= 512) samples; that is enough for a
// guitar's low E (82 Hz) and trades some stability below ~40 Hz for latency.
inline float yinPitch(const float* x, int n, int rate) {
    const int tauMax = std::min(rate / 30, n * 3 / 4);
    const int tauMin = std::max(2, rate / 1200);
    const int W = n - tauMax;
    if (W < 64 || tauMax <= tauMin + 2) return 0.f;
    double e = 0;
    for (int j = 0; j < W; j++) e += double(x[j]) * x[j];
    if (std::sqrt(e / W) < 0.002) return 0.f;  // silence / noise floor
    std::vector<float> cm(tauMax + 1);
    double run = 0;
    cm[0] = 1.f;
    for (int t = 1; t <= tauMax; t++) {
        double d = 0;
        for (int j = 0; j < W; j++) { double v = double(x[j]) - x[j + t]; d += v * v; }
        run += d;
        cm[t] = run > 0 ? static_cast<float>(d * t / run) : 1.f;
    }
    int tau = -1;
    for (int t = tauMin; t < tauMax; t++) {
        if (cm[t] < 0.15f) {
            while (t + 1 < tauMax && cm[t + 1] < cm[t]) t++;
            tau = t;
            break;
        }
    }
    if (tau < 0) return 0.f;
    double best = tau;
    if (tau > 1 && tau < tauMax) {  // parabolic interpolation around the minimum
        double a = cm[tau - 1], b = cm[tau], c = cm[tau + 1], den = a - 2 * b + c;
        if (std::fabs(den) > 1e-12) best = tau + 0.5 * (a - c) / den;
    }
    float hz = static_cast<float>(rate / best);
    return (hz >= 30.f && hz <= 1200.f) ? hz : 0.f;
}

// Synthesizes click + noise at a known delay and checks the detector. Defined in Dsp.cpp.
bool dspSelfTest();
