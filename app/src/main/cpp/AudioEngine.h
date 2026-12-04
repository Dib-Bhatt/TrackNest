#pragma once

#include <oboe/Oboe.h>
#include <oboe/FullDuplexStream.h>

#include <atomic>
#include <cstdint>
#include <cstdio>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "Fx.h"
#include "Mix.h"

// Single-producer / single-consumer lock-free float ring (capacity is a power of two).
struct SpscRing {
    std::vector<float> buf;
    size_t mask = 0;
    std::atomic<uint64_t> head{0}, tail{0};  // head: written by producer, tail: by consumer

    void init(size_t minCapacity) {
        size_t cap = 1;
        while (cap < minCapacity) cap <<= 1;
        buf.assign(cap, 0.f);
        mask = cap - 1;
        head = 0;
        tail = 0;
    }
    // Returns frames actually pushed (drops the rest if full).
    size_t push(const float* src, size_t n) {
        uint64_t h = head.load(std::memory_order_relaxed), t = tail.load(std::memory_order_acquire);
        size_t room = buf.size() - static_cast<size_t>(h - t);
        if (n > room) n = room;
        for (size_t i = 0; i < n; i++) buf[(h + i) & mask] = src[i];
        head.store(h + n, std::memory_order_release);
        return n;
    }
    size_t pop(float* dst, size_t n) {
        uint64_t t = tail.load(std::memory_order_relaxed), h = head.load(std::memory_order_acquire);
        size_t avail = static_cast<size_t>(h - t);
        if (n > avail) n = avail;
        for (size_t i = 0; i < n; i++) dst[i] = buf[(t + i) & mask];
        tail.store(t + n, std::memory_order_release);
        return n;
    }
};

// Audio path configurations (codes shared with Kotlin `object AudioConfig`).
//   0 exclusive out + exclusive in, Float     1 exclusive out + in, I16
//   2 exclusive out + shared in, Float        3 shared out + in, Float (always available)
// Each is tried with input presets Unprocessed then VoicePerformance.
constexpr int kCfgShared = 3;

class AudioEngine : public oboe::FullDuplexStream,
                    public oboe::AudioStreamErrorCallback,
                    public std::enable_shared_from_this<AudioEngine> {
public:
    static constexpr int kMaxTracks = 16;
    static constexpr int kMaxBuffers = 1024;  // loadBuffer ids 0..1023 (ids above are used by setTrack)

    // Lifecycle
    bool startEngine();
    void stopEngine();
    bool restartEngine();
    int sampleRate() const { return rate.load(); }

    // Audio path / latency
    std::string probeConfigs();  // blocking; leaves the engine running on the best config
    void setPreferredConfig(int code) { preferredCfg = code; }
    int activeConfig() const { return activeCfg.load(); }
    float callbackLoad() const { return cbLoad.load(std::memory_order_relaxed); }
    double monitorLatencyMs();
    void setManualOffsetMs(float ms) { manualOffsetMs = (ms == ms) ? std::min(500.f, std::max(-500.f, ms)) : 0.f; }
    int64_t lastTakeCompensationFrames() const { return lastComp.load(); }

    // Buffers + clips. Buffers are immutable float arrays; a track plays a table of clips.
    void loadBuffer(int id, const float* mono, size_t frames);
    void freeBuffer(int id);  // deferred until no live clip table references the data
    // Callable while playing: the table is swapped in atomically at the start of a callback.
    bool setTrackClips(int track, const int* bufIds, const int64_t* starts, const int64_t* offsets,
                       const int64_t* lengths, int n);
    /** Per-clip fade lengths in frames (index = clip index of the next setTrackClips call; 0 = default). */
    void setTrackClipFades(int track, const int* fadeIn, const int* fadeOut, int n);
    void setTrackCount(int n) { numTracks = std::min(kMaxTracks, std::max(0, n)); }
    // Legacy API: one buffer + one clip per track.
    void clearTracks();
    void setTrack(int index, const float* mono, size_t frames, int64_t startFrame);

    void setTrackGain(int i, float g) { if (valid(i)) tracks[i].gain = g; }
    void setTrackMute(int i, bool m) { if (valid(i)) tracks[i].mute = m; }
    void setTrackSolo(int i, bool s) { if (valid(i)) tracks[i].solo = s; }
    void setTrackPan(int i, float pan) { if (valid(i)) tracks[i].pan = fxClampPan(pan); }
    void setTrackParam(int i, int param, float v) {
        if (valid(i) && param >= 0 && param < FxParam::PARAM_COUNT) tracks[i].params[param] = fxClamp(param, v);
    }
    float trackPeak(int i) { return valid(i) ? tracks[i].peak.exchange(0.f) : 0.f; }

    // Live input / monitoring
    void setInputTrack(int i) { inputTrack = valid(i) ? i : -1; }
    // Up to +36 dB: the Unprocessed phone mic is ~30 dB quieter than an AGC'd voice mic.
    void setInputGain(float g) { inputGain = (g == g) ? std::min(64.f, std::max(0.f, g)) : 1.f; }
    // 0 = let Android pick (a plugged headset's mic); else an AudioDeviceInfo id. Applied on next (re)open.
    void setInputDevice(int id) { inputDeviceId = id > 0 ? id : 0; }
    void setNoiseReduction(bool on) { nrOn = on; }
    float inputPeak() { return inPeak.exchange(0.f); }
    int livePeaks(float* dst, int cap) { return cap > 0 ? static_cast<int>(peakRing.pop(dst, cap)) : 0; }

    // Metronome (output only; never recorded or rendered)
    void setMetronome(bool on, float bpm, int beatsPerBar) {
        metroBpm = std::min(400.f, std::max(20.f, bpm == bpm ? bpm : 120.f));
        metroBeats = std::min(16, std::max(1, beatsPerBar));
        metroOn = on;
    }
    void setMetronomeVolume(float v) { metroVol = (v == v) ? std::min(1.f, std::max(0.f, v)) : 0.5f; }

    // Tuner
    void setTuner(bool on);
    float tunerHz();

    // Offline mix of all tracks (current clip tables, FX/gain/pan/mute/solo, no loop) to a 16-bit
    // stereo WAV. Blocking.
    bool renderMix(const std::string& wavPath, int64_t totalFrames);

    // Transport
    void play(int64_t fromFrame);
    void pause();
    void seek(int64_t frame);  // works while playing; resets FX tails
    void setLoop(bool on, int64_t startFrame, int64_t endFrame);
    void setCountIn(int bars) { countInBars = std::min(8, std::max(0, bars)); }
    int64_t positionFrames() const { return playhead.load(); }
    bool isPlaying() const { return playing.load(); }
    void setMonitoring(bool on) { monitoring = on; }

    // Recording
    bool startRecording(const std::string& wavPath);
    int64_t stopRecording();

    // Latency
    int roundTripLatencyFrames();
    double reportedLatencyMs();
    void setLatencyOverrideFrames(int f) { latencyOverride = f; }
    int calibrate();
    int xrunCount();

    // Oboe callbacks
    oboe::DataCallbackResult onBothStreamsReady(const void* in, int nIn, void* out, int nOut) override;
    // Replaces FullDuplexStream's version, which stops the OUTPUT (silencing playback) whenever the
    // input read fails, e.g. on a USB-C headset route; ours keeps playing with no input instead.
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream* s, void* audioData, int32_t numFrames) override;
    void onErrorAfterClose(oboe::AudioStream* s, oboe::Result r) override;

private:
    struct Track {
        ClipTable tab[2];                    // double buffer; the callback reads tab[active]
        std::atomic<int> active{0};
        std::atomic<bool> pending{false};    // inactive table holds a newer version
        std::atomic<float> gain{1.f};
        std::atomic<bool> mute{false}, solo{false};
        std::atomic<float> pan{0.f}, peak{0.f};
        std::atomic<float> params[FxParam::PARAM_COUNT];
        Track() { fxDefaults(params); }
    };
    // Per-track DSP state touched only by the audio callback (or by renderMix on its own copy).
    struct TrackRt {
        FxChain fx;
        float k[4] = {0, 0, 0, 0};  // last applied gain*pan mid/side coefficients, for per-block ramps
        bool ramped = false;
        int64_t tailLeft = 0;     // frames the FX may still ring after the last clip sample
    };

    static float fxClampPan(float p) { return p == p ? std::min(1.f, std::max(-1.f, p)) : 0.f; }
    static void atomicMax(std::atomic<float>& a, float v) {
        float cur = a.load(std::memory_order_relaxed);
        while (v > cur && !a.compare_exchange_weak(cur, v, std::memory_order_relaxed)) {}
    }
    void renderBlock(const float* in, int nIn, float* out, int nOut);
    void mixTracks(float* out, const Seg* segs, int nSeg, const ClipTable* const* tabs, TrackRt* rt, bool live);
    void renderMetronome(float* out, int n, int64_t ph);

    // clip/buffer bookkeeping (JNI threads; edMutex held)
    bool referencedLocked(const float* data) const;
    void collectRetiredLocked();
    void publishLocked(int track, const ClipTable& t);

    static bool valid(int i) { return i >= 0 && i < kMaxTracks; }
    bool openStreamsLocked();
    bool tryOpenLocked(int cfg, oboe::InputPreset preset, std::string* note);
    void closeStreamsLocked();
    double reportedLatencyMsLocked();
    int roundTripLatencyFramesLocked();
    int64_t computeCompensationFrames();  // writer thread, see Mix.h for the math
    void writerLoop();

    // Streams. Guarded by lifeMutex (never touched by the audio callback except via the helper).
    std::mutex lifeMutex;
    std::shared_ptr<oboe::AudioStream> outStream, inStream;
    std::atomic<bool> wantRunning{false};
    std::atomic<int> rate{0};
    int tunedXruns = 0;
    bool outFloat = true, inFloat = true;       // actual stream formats (set before start)
    std::vector<float> outScratch, inScratch;   // I16 conversion buffers, sized at open
    std::vector<float> inRaw;                    // raw input read buffer (float or int16 frames), sized at open
    int scratchFrames = 0;
    int clipFadeIn[kMaxTracks][kMaxClips] = {};   // guarded by edMutex; applied by setTrackClips
    int clipFadeOut[kMaxTracks][kMaxClips] = {};
    int fadeFrames = 144;                       // 3 ms clip-edge fade
    int cfgBroken[4] = {};                      // configs that disconnected right after starting
    int probeWinner = -1, winnerPreset = 0;
    std::atomic<int> preferredCfg{-1}, activeCfg{-1};
    std::atomic<bool> probing{false}, errorFlag{false}, streamsRunning{false};
    std::atomic<int64_t> startNs{0};
    std::atomic<uint64_t> cbCount{0};
    std::atomic<float> cbLoad{0.f};
    std::mutex probeMutex;

    // Tracks / transport (touched by the callback through atomics only)
    Track tracks[kMaxTracks];
    std::atomic<int> numTracks{0};
    std::atomic<bool> playing{false}, monitoring{false};
    std::atomic<int64_t> playhead{0};
    static constexpr int64_t kNoSeek = INT64_MIN;
    std::atomic<int64_t> seekTo{kNoSeek};
    std::atomic<bool> loopOn{false};
    std::atomic<int64_t> loopS{0}, loopE{0};
    std::atomic<int> latencyOverride{-1};
    std::atomic<float> manualOffsetMs{0.f};
    TrackRt rt[kMaxTracks];
    FxChain inputChain;
    std::atomic<int> inputTrack{-1};
    std::atomic<float> inputGain{1.f}, inPeak{0.f};
    std::atomic<bool> fxFlush{false};  // set by play()/seek(); callback clears stale delay/reverb tails
    float inGainCur = 1.f;             // callback-only
    MasterLimiter limiter;             // callback-only
    std::atomic<int> inputDeviceId{0};
    std::atomic<bool> nrOn{true};
    // Input cleaner (callback-only): 80 Hz high-pass + 1:2 downward expander below -50 dBFS, so hiss
    // between notes drops away while playing passes untouched. Recorded audio is cleaned too.
    float nrX = 0.f, nrY = 0.f, nrEnv = 0.f, nrG = 1.f;
    inline float cleanInput(float x, float hpA) {
        nrY = hpA * (nrY + x - nrX);
        nrX = x;
        const float a = std::fabs(nrY);
        nrEnv = a > nrEnv ? nrEnv + 0.3f * (a - nrEnv) : nrEnv * 0.9995f;  // fast attack, ~40 ms release
        // Gentle: -60 dBFS knee, at most -10 dB, so soft playing is never gated into a flat line.
        constexpr float thr = 0.001f;
        const float target = nrEnv >= thr ? 1.f : std::max(0.3f, nrEnv / thr);
        nrG += (target - nrG) * (target > nrG ? 0.05f : 0.002f);            // open fast, close gently
        return nrY * nrG;
    }
    float inBuf[FxChain::kBlock], monL[FxChain::kBlock], monR[FxChain::kBlock];  // callback-only
    SpscRing peakRing;                 // per-256-input-frame peaks for the live waveform
    float lpMax = 0.f;                 // callback-only
    int lpCnt = 0;

    // Buffers (edMutex). bufs[kMaxBuffers + i] is the legacy setTrack buffer of track i.
    std::mutex edMutex;
    std::unique_ptr<std::vector<float>> bufs[kMaxBuffers + kMaxTracks];
    std::vector<std::unique_ptr<std::vector<float>>> retired;
    std::atomic<int> renderGuard{0};   // >0: an offline render holds clip buffers

    // Metronome
    std::atomic<bool> metroOn{false};
    std::atomic<float> metroBpm{120.f}, metroVol{0.5f};
    std::atomic<int> metroBeats{4};
    int clickLeft = 0;       // callback-only click synth state
    float clickEnv = 0, clickDecay = 0, clickPhase = 0, clickW = 0;

    // Count-in (callback counts down; recording + transport start when it reaches 0)
    std::atomic<int> countInBars{0};
    std::atomic<int64_t> countLeft{0};
    std::atomic<bool> ciReset{false};
    int64_t ciPos = 0;       // callback-only

    // Tuner
    static constexpr int kTunerRing = 4096, kTunerWin = 2048;
    std::atomic<bool> tunerOn{false};
    std::atomic<uint64_t> tunerPos{0};
    std::atomic<float> tunerRing[kTunerRing];

    // Recording
    std::mutex recMutex;  // serializes startRecording/stopRecording/calibrate
    SpscRing ring;
    std::atomic<bool> recording{false};
    std::atomic<int64_t> recStart{-1};   // timeline frame (playhead) of the first captured callback
    std::atomic<int64_t> recW0{0}, recR0{0};  // output / input stream frame indices at that callback
    std::atomic<int64_t> recComp{0};     // compensation chosen by the writer
    std::atomic<int64_t> lastComp{0};
    std::atomic<bool> writerRun{false};
    std::thread writer;
    FILE* wav = nullptr;
    uint64_t wavFrames = 0;              // written by writer, read after join

    // Calibration (state: 0 idle, 1 capturing, 2 done)
    std::atomic<int> cal{0};
    std::vector<float> calClick, calIn;
    int calOut = 0, calInCount = 0;      // callback-only while cal == 1
};
