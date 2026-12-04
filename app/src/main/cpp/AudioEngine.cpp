#include "AudioEngine.h"

#include <android/log.h>
#include <time.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>

#include "Dsp.h"

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "TrackNest", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "TrackNest", __VA_ARGS__)

using namespace std::chrono_literals;

namespace {
// 44-byte canonical header, IEEE float (tag 3), mono, 32-bit.
// shortcut: no 'fact' chunk / 18-byte fmt (strictly required for non-PCM by the spec, but every
// common reader accepts this); upgrade if a strict consumer rejects the files.
void writeWavHeader(FILE* f, int rate, uint64_t dataBytes) {
    uint8_t h[44];
    auto put32 = [&](int o, uint32_t v) { for (int i = 0; i < 4; i++) h[o + i] = (v >> (8 * i)) & 0xff; };
    auto put16 = [&](int o, uint16_t v) { h[o] = v & 0xff; h[o + 1] = v >> 8; };
    memcpy(h, "RIFF", 4);  put32(4, static_cast<uint32_t>(36 + dataBytes));
    memcpy(h + 8, "WAVEfmt ", 8);
    put32(16, 16); put16(20, 3); put16(22, 1);
    put32(24, rate); put32(28, rate * 4); put16(32, 4); put16(34, 32);
    memcpy(h + 36, "data", 4); put32(40, static_cast<uint32_t>(dataBytes));
    fwrite(h, 1, sizeof(h), f);
}

// CLOCK_MONOTONIC via the vDSO: a few ns, no kernel entry, no locks -> allowed in the audio callback.
inline int64_t nowNs() {
    timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<int64_t>(ts.tv_sec) * 1000000000LL + ts.tv_nsec;
}

const char* presetName(oboe::InputPreset p) {
    switch (p) {
        case oboe::InputPreset::Unprocessed: return "Unprocessed";
        case oboe::InputPreset::VoicePerformance: return "VoicePerformance";
        case oboe::InputPreset::VoiceRecognition: return "VoiceRecognition";
        default: return "other";
    }
}
const char* cfgName(int c) {
    switch (c) {
        case 0: return "excl-out+in float";
        case 1: return "excl-out+in i16";
        case 2: return "excl-out/shared-in float";
        default: return "shared float";
    }
}
}  // namespace

// ---------------------------------------------------------------- streams

bool AudioEngine::startEngine() {
    std::lock_guard<std::mutex> g(lifeMutex);
    wantRunning = true;
    return outStream ? true : openStreamsLocked();
}

void AudioEngine::stopEngine() {
    stopRecording();  // finalizes the WAV if one is open (no-op otherwise)
    std::lock_guard<std::mutex> g(lifeMutex);
    wantRunning = false;
    playing = false;
    countLeft = 0;
    closeStreamsLocked();
}

// Keeps tracks, gains, transport position and settings; only the Oboe streams are recycled.
bool AudioEngine::restartEngine() {
    std::lock_guard<std::mutex> g(lifeMutex);
    closeStreamsLocked();
    wantRunning = true;
    return openStreamsLocked();
}

// Opens the engine's normal (non-probing) configuration. Order: the user's preferred config, the
// probe winner, else (auto, unprobed) exclusive float; shared is always the last resort. Configs
// that disconnected right after starting are remembered in cfgBroken and skipped, so the stale
// stream's async disconnect callback can't loop restarts.
bool AudioEngine::openStreamsLocked() {
    int order[4], n = 0;
    auto add = [&](int c) {
        if (c < 0 || c > kCfgShared) return;
        if (c != kCfgShared && cfgBroken[c]) return;
        for (int i = 0; i < n; i++) if (order[i] == c) return;
        order[n++] = c;
    };
    const int pref = preferredCfg.load();
    add(pref);
    add(probeWinner);
    if (pref < 0 && probeWinner < 0) add(0);
    add(kCfgShared);
    const oboe::InputPreset all[] = {oboe::InputPreset::Unprocessed, oboe::InputPreset::VoicePerformance,
                                     oboe::InputPreset::VoiceRecognition};
    for (int k = 0; k < n; k++) {
        const int cfg = order[k];
        for (int j = 0; j < 3; j++) {
            // the preset that survived probing goes first for the winning config
            oboe::InputPreset p = all[j];
            if (cfg == probeWinner) p = all[(winnerPreset + j) % 3];
            std::string note;
            if (tryOpenLocked(cfg, p, &note)) { LOGI("%s", note.c_str()); return true; }
            LOGE("%s", note.c_str());
        }
        if (cfg != kCfgShared) cfgBroken[cfg] = 1;
        LOGI("config %d (%s) failed; trying the next one", cfg, cfgName(cfg));
    }
    return false;
}

// Opens + starts one specific configuration. On failure everything is closed and `note` explains.
bool AudioEngine::tryOpenLocked(int cfg, oboe::InputPreset preset, std::string* note) {
    closeStreamsLocked();
    char buf[320];
    const bool outEx = cfg <= 2, inEx = cfg <= 1;
    const oboe::AudioFormat fmt = cfg == 1 ? oboe::AudioFormat::I16 : oboe::AudioFormat::Float;
    auto fail = [&](const char* what, oboe::Result r) {
        snprintf(buf, sizeof(buf), "cfg %d (%s) preset=%s: %s %s", cfg, cfgName(cfg), presetName(preset), what,
                 oboe::convertToText(r));
        *note = buf;
        closeStreamsLocked();
        return false;
    };

    oboe::AudioStreamBuilder ob;
    ob.setDirection(oboe::Direction::Output)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(outEx ? oboe::SharingMode::Exclusive : oboe::SharingMode::Shared)
        ->setUsage(oboe::Usage::Media)
        ->setFormat(fmt)
        ->setChannelCount(oboe::ChannelCount::Stereo)
        ->setDataCallback(shared_from_this())
        ->setErrorCallback(shared_from_this());
    oboe::Result r = ob.openStream(outStream);
    if (r != oboe::Result::OK) { outStream.reset(); return fail("output open failed:", r); }
    const int sr = outStream->getSampleRate();
    const int burst = outStream->getFramesPerBurst();
    if (outStream->getChannelCount() != 2) return fail("output is not stereo:", oboe::Result::ErrorInvalidFormat);
    const bool outExcl = outStream->getSharingMode() == oboe::SharingMode::Exclusive;
    outStream->setBufferSizeInFrames(outExcl ? burst : 2 * burst);  // 1 burst exclusive, 2 shared
    outStream->setPerformanceHintEnabled(true);                     // ADPF (a no-op where unsupported)

    oboe::AudioStreamBuilder ib;
    ib.setDirection(oboe::Direction::Input)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(inEx ? oboe::SharingMode::Exclusive : oboe::SharingMode::Shared)
        ->setFormat(fmt)
        ->setChannelCount(oboe::ChannelCount::Mono)
        ->setSampleRate(sr)
        ->setBufferCapacityInFrames(outStream->getBufferCapacityInFrames() * 2)
        ->setInputPreset(preset)
        ->setDeviceId(inputDeviceId.load());  // the phone's own mic even when a headset is plugged in
    r = ib.openStream(inStream);
    if (r != oboe::Result::OK) { inStream.reset(); return fail("input open failed:", r); }
    if (inStream->getChannelCount() != 1) return fail("input is not mono:", oboe::Result::ErrorInvalidFormat);
    const oboe::AudioFormat of = outStream->getFormat(), inf = inStream->getFormat();
    if ((of != oboe::AudioFormat::Float && of != oboe::AudioFormat::I16) ||
        (inf != oboe::AudioFormat::Float && inf != oboe::AudioFormat::I16))
        return fail("unsupported sample format:", oboe::Result::ErrorInvalidFormat);
    outFloat = of == oboe::AudioFormat::Float;
    inFloat = inf == oboe::AudioFormat::Float;

    // Preallocate everything the callback or writer will touch.
    // (no recMutex here: startRecording takes recMutex -> lifeMutex, so the reverse would deadlock;
    // the callback is not running while streams are being (re)opened)
    if (!wav) ring.init(static_cast<size_t>(sr) * 10);
    if (peakRing.buf.empty()) peakRing.init(8192);
    scratchFrames = std::max(4096, outStream->getBufferCapacityInFrames());
    outScratch.assign(static_cast<size_t>(scratchFrames) * 2, 0.f);
    inScratch.assign(static_cast<size_t>(scratchFrames), 0.f);
    inRaw.assign(static_cast<size_t>(scratchFrames), 0.f);  // float-sized, so it also fits int16 frames
    calClick = makeClick(sr);
    calIn.assign(sr, 0.f);  // ~1 s capture window
    for (TrackRt& t : rt) t.fx.prepare(sr);  // all FX memory is allocated here, never in the callback
    inputChain.prepare(sr);
    clickDecay = std::exp(std::log(0.001f) / (0.015f * sr));  // -60 dB over the ~15 ms click
    fadeFrames = std::max(1, sr * 3 / 1000);
    rate = sr;
    tunedXruns = 0;
    cbCount = 0;
    cbLoad = 0.f;
    errorFlag = false;
    lpMax = 0.f; lpCnt = 0;

    setSharedOutputStream(outStream);
    setSharedInputStream(inStream);
    setNumInputBurstsCushion(0);  // smallest input cushion (0 may glitch on a weak device; xrun growth covers it)
    r = oboe::FullDuplexStream::start();
    if (r != oboe::Result::OK) return fail("start failed:", r);
    activeCfg = cfg;
    startNs = nowNs();
    streamsRunning = true;
    snprintf(buf, sizeof(buf),
             "config %d (%s) preset=%s rate=%d burst=%d outBuf=%d outShare=%d inShare=%d outFmt=%s inFmt=%s "
             "outPerf=%d inPerf=%d inRate=%d",
             cfg, cfgName(cfg), presetName(preset), sr, burst, outStream->getBufferSizeInFrames(),
             static_cast<int>(outStream->getSharingMode()), static_cast<int>(inStream->getSharingMode()),
             outFloat ? "float" : "i16", inFloat ? "float" : "i16",
             static_cast<int>(outStream->getPerformanceMode()), static_cast<int>(inStream->getPerformanceMode()),
             inStream->getSampleRate());
    *note = buf;
    return true;
}

void AudioEngine::closeStreamsLocked() {
    streamsRunning = false;
    for (auto* s : {&outStream, &inStream}) {
        if (*s) {
            (*s)->requestStop();
            (*s)->close();
            s->reset();
        }
    }
    rate = 0;
}

// Disconnect (e.g. headset unplugged): Oboe already closed the output; rebuild on a helper thread
// because we must not close/open streams from Oboe's error thread.
void AudioEngine::onErrorAfterClose(oboe::AudioStream* s, oboe::Result r) {
    // Ignore late errors from streams we already replaced (e.g. a failed probe attempt).
    if (s != outStream.get() && s != inStream.get()) return;
    if (r == oboe::Result::ErrorDisconnected) errorFlag = true;
    if (probing.load()) return;  // the probe judges this attempt itself
    if (r == oboe::Result::ErrorDisconnected && wantRunning.load()) {
        const int c = activeCfg.load();
        if (c >= 0 && c < kCfgShared && nowNs() - startNs.load() < 2000000000LL) cfgBroken[c] = 1;  // died on arrival
        std::thread([self = shared_from_this()] { self->restartEngine(); }).detach();
    }
}

// Tries each config (exclusive float, exclusive i16, exclusive-out/shared-in, shared) with input
// presets Unprocessed then VoicePerformance. A config wins when it opens, starts, delivers
// callbacks and has no disconnect error within 500 ms. Stops at the first winner and leaves the
// engine running on it.
std::string AudioEngine::probeConfigs() {
    std::lock_guard<std::mutex> pg(probeMutex);
    std::string log;
    {
        std::lock_guard<std::mutex> rg(recMutex);
        if (wav) return "probe skipped: recording in progress\n";
    }
    probing = true;
    wantRunning = true;
    playing = false;
    const oboe::InputPreset presets[] = {oboe::InputPreset::Unprocessed, oboe::InputPreset::VoicePerformance};
    int winner = -1, winPreset = 0;
    for (int cfg = 0; cfg <= kCfgShared && winner < 0; cfg++) {
        for (int j = 0; j < 2 && winner < 0; j++) {
            std::string note;
            bool ok;
            {
                std::lock_guard<std::mutex> g(lifeMutex);
                ok = tryOpenLocked(cfg, presets[j], &note);
            }
            if (!ok) { log += "FAIL " + note + "\n"; LOGE("probe: %s", note.c_str()); continue; }
            std::this_thread::sleep_for(500ms);
            std::lock_guard<std::mutex> g(lifeMutex);
            const bool alive = outStream && inStream && !errorFlag.load() && cbCount.load() > 8;
            char b[200] = "";
            if (outStream && inStream) {
                auto o = outStream->calculateLatencyMillis();
                auto i = inStream->calculateLatencyMillis();
                snprintf(b, sizeof(b), " | callbacks=%llu burst=%d outBuf=%d latency out=%.1fms in=%.1fms xruns=%d",
                         static_cast<unsigned long long>(cbCount.load()), outStream->getFramesPerBurst(),
                         outStream->getBufferSizeInFrames(), o ? o.value() : -1.0, i ? i.value() : -1.0,
                         outStream->getXRunCount() ? outStream->getXRunCount().value() : -1);
            }
            log += std::string(alive ? "OK   " : "FAIL(disconnected/no callbacks) ") + note + b + "\n";
            LOGI("probe: %s%s %s", alive ? "OK " : "FAIL ", note.c_str(), b);
            if (alive) { winner = cfg; winPreset = j; }
            else closeStreamsLocked();
        }
    }
    {
        std::lock_guard<std::mutex> g(lifeMutex);
        if (winner >= 0) {
            probeWinner = winner;
            winnerPreset = winPreset;
            for (int& c : cfgBroken) c = 0;
            log += std::string("WINNER ") + std::to_string(winner) + " (" + cfgName(winner) + ")\n";
        } else {
            log += "no config survived; reopening the default path\n";
            closeStreamsLocked();
            wantRunning = true;
            if (!openStreamsLocked()) log += "default path failed to open too\n";
        }
    }
    probing = false;
    return log;
}

// ---------------------------------------------------------------- buffers / clips / tracks

bool AudioEngine::referencedLocked(const float* data) const {
    for (int t = 0; t < kMaxTracks; t++) {
        const Track& tr = tracks[t];
        const int a = tr.active.load(std::memory_order_acquire);
        // the inactive table only matters while it is waiting to be adopted by the callback
        for (int k = 0; k < 2; k++) {
            if (k != a && !tr.pending.load(std::memory_order_acquire)) continue;
            for (int i = 0; i < tr.tab[k].n; i++) if (tr.tab[k].c[i].data == data) return true;
        }
    }
    return false;
}

// A replaced/freed buffer is only destroyed once no live (or about-to-be-live) table points at it.
// Runs on the JNI/engine thread; the audio callback never frees anything.
void AudioEngine::collectRetiredLocked() {
    if (renderGuard.load() > 0) return;
    for (size_t i = 0; i < retired.size();) {
        if (!referencedLocked(retired[i]->data())) retired.erase(retired.begin() + static_cast<long>(i));
        else i++;
    }
}

void AudioEngine::loadBuffer(int id, const float* mono, size_t frames) {
    if (id < 0 || id >= kMaxBuffers + kMaxTracks) return;
    auto nb = std::make_unique<std::vector<float>>(mono, mono + frames);
    std::lock_guard<std::mutex> g(edMutex);
    if (bufs[id]) retired.push_back(std::move(bufs[id]));
    bufs[id] = std::move(nb);
    collectRetiredLocked();
}

void AudioEngine::freeBuffer(int id) {
    if (id < 0 || id >= kMaxBuffers + kMaxTracks) return;
    std::lock_guard<std::mutex> g(edMutex);
    if (bufs[id]) retired.push_back(std::move(bufs[id]));
    collectRetiredLocked();
}

// Writes `t` into the inactive slot and asks the callback to adopt it. While the engine runs we wait
// (<= 250 ms) until the previous publish was adopted, so the slot we write is never the one the
// callback is about to flip to.
void AudioEngine::publishLocked(int track, const ClipTable& t) {
    Track& tr = tracks[track];
    for (int i = 0; i < 250 && streamsRunning.load() && tr.pending.load(std::memory_order_acquire); i++)
        std::this_thread::sleep_for(1ms);
    const int inactive = 1 - tr.active.load(std::memory_order_acquire);
    tr.tab[inactive] = t;
    tr.pending.store(true, std::memory_order_release);
    if (track + 1 > numTracks.load()) numTracks.store(track + 1, std::memory_order_release);
}

bool AudioEngine::setTrackClips(int track, const int* ids, const int64_t* starts, const int64_t* offsets,
                                const int64_t* lengths, int n) {
    if (!valid(track) || n < 0) return false;
    std::lock_guard<std::mutex> g(edMutex);
    auto t = std::make_unique<ClipTable>();
    for (int i = 0; i < n && t->n < kMaxClips; i++) {
        const int id = ids[i];
        if (id < 0 || id >= kMaxBuffers + kMaxTracks || !bufs[id]) continue;
        const int64_t blen = static_cast<int64_t>(bufs[id]->size());
        const int64_t off = std::min(std::max<int64_t>(0, offsets[i]), blen);
        const int64_t len = std::min(std::max<int64_t>(0, lengths[i]), blen - off);
        if (len <= 0) continue;
        t->c[t->n++] = ClipRef{bufs[id]->data(), starts[i], off, len,
                               i < kMaxClips ? clipFadeIn[track][i] : 0, i < kMaxClips ? clipFadeOut[track][i] : 0};
    }
    publishLocked(track, *t);
    collectRetiredLocked();
    return true;
}

void AudioEngine::setTrackClipFades(int track, const int* fi, const int* fo, int n) {
    if (!valid(track)) return;
    std::lock_guard<std::mutex> g(edMutex);
    for (int i = 0; i < kMaxClips; i++) {
        clipFadeIn[track][i] = (i < n && fi[i] > 0) ? fi[i] : 0;
        clipFadeOut[track][i] = (i < n && fo[i] > 0) ? fo[i] : 0;
    }
}

void AudioEngine::clearTracks() {
    std::lock_guard<std::mutex> g(edMutex);
    const ClipTable empty;
    for (int t = 0; t < kMaxTracks; t++) publishLocked(t, empty);
    numTracks = 0;
    for (int t = 0; t < kMaxTracks; t++)
        if (bufs[kMaxBuffers + t]) retired.push_back(std::move(bufs[kMaxBuffers + t]));
    collectRetiredLocked();
}

void AudioEngine::setTrack(int index, const float* mono, size_t frames, int64_t startFrame) {
    if (!valid(index)) return;
    const int id = kMaxBuffers + index;
    loadBuffer(id, mono, frames);
    const int64_t len = static_cast<int64_t>(frames), off = 0;
    setTrackClipFades(index, nullptr, nullptr, 0);
    setTrackClips(index, &id, &startFrame, &off, &len, 1);
}

// ---------------------------------------------------------------- transport

void AudioEngine::play(int64_t fromFrame) {
    fxFlush = true;  // drop reverb/delay tails left over from the previous position
    seekTo = fromFrame;
    playhead = fromFrame;
    playing = true;
}

void AudioEngine::pause() {
    playing = false;
    recording = false;  // stops capture only; stopRecording() finalizes the file
    countLeft = 0;      // cancels a count-in
}

void AudioEngine::seek(int64_t frame) {
    if (frame < 0) frame = 0;
    seekTo = frame;  // the callback applies it (and flushes FX tails) at its next block
    playhead = frame;
}

void AudioEngine::setLoop(bool on, int64_t s, int64_t e) {
    loopS = s;
    loopE = e;
    loopOn = on;
}

// ---------------------------------------------------------------- latency

double AudioEngine::reportedLatencyMsLocked() {
    if (!outStream || !inStream) return -1;
    auto o = outStream->calculateLatencyMillis();
    auto i = inStream->calculateLatencyMillis();
    if (!o || !i) return -1;
    return o.value() + i.value();
}

double AudioEngine::reportedLatencyMs() {
    std::lock_guard<std::mutex> g(lifeMutex);
    return reportedLatencyMsLocked();
}

// What the player hears: input + output latency. Falls back to a buffer-size estimate while the
// streams have no timestamps yet.
double AudioEngine::monitorLatencyMs() {
    std::lock_guard<std::mutex> g(lifeMutex);
    const double ms = reportedLatencyMsLocked();
    if (ms >= 0) return ms;
    if (!outStream || !inStream || rate.load() == 0) return -1;
    return 1000.0 * (outStream->getBufferSizeInFrames() + inStream->getFramesPerBurst()) / rate.load();
}

int AudioEngine::roundTripLatencyFramesLocked() {
    int ov = latencyOverride.load();
    if (ov >= 0) return ov;
    double ms = reportedLatencyMsLocked();
    if (ms >= 0) return static_cast<int>(std::lround(ms * rate.load() / 1000.0));
    // shortcut: timestamps unavailable (common right after start) -> estimate from buffer sizes;
    // ignores hardware/driver latency, so it under-compensates. Prefer calibrate() on such devices.
    if (!outStream || !inStream) return 0;
    return outStream->getBufferSizeInFrames() + inStream->getFramesPerBurst();
}

int AudioEngine::roundTripLatencyFrames() {
    std::lock_guard<std::mutex> g(lifeMutex);
    return roundTripLatencyFramesLocked();
}

// Buffer tuning lives here (JNI-polled, non-realtime thread) rather than in the callback:
// Oboe does not document setBufferSizeInFrames as callback-safe (it may take locks / call into
// the HAL), and the callback must stay lock- and syscall-free. Kotlin polls this periodically.
// Each new xrun grows the output buffer by one burst, capped at 4 bursts (more is just latency).
int AudioEngine::xrunCount() {
    std::lock_guard<std::mutex> g(lifeMutex);
    if (!outStream) return 0;
    auto r = outStream->getXRunCount();
    if (!r) return tunedXruns;
    int x = r.value();
    if (x > tunedXruns) {
        tunedXruns = x;
        const int burst = outStream->getFramesPerBurst();
        const int cur = outStream->getBufferSizeInFrames();
        const int want = std::min({cur + burst, 4 * burst, outStream->getBufferCapacityInFrames()});
        if (want > cur) {
            outStream->setBufferSizeInFrames(want);
            LOGI("xrun #%d: output buffer %d -> %d frames (%d bursts)", x, cur, outStream->getBufferSizeInFrames(),
                 burst > 0 ? outStream->getBufferSizeInFrames() / burst : 0);
        } else {
            LOGI("xrun #%d: buffer already at cap (%d frames)", x, cur);
        }
    }
    return x;
}

// ---------------------------------------------------------------- recording

bool AudioEngine::startRecording(const std::string& path) {
    std::lock_guard<std::mutex> g(recMutex);
    int sr = rate.load();
    if (sr == 0 || wav) return false;
    wav = fopen(path.c_str(), "wb");
    if (!wav) {
        LOGE("cannot open %s", path.c_str());
        return false;
    }
    writeWavHeader(wav, sr, 0);  // sizes patched in stopRecording
    ring.head = 0;
    ring.tail = 0;
    wavFrames = 0;
    recStart = -1;
    recComp = 0;
    writerRun = true;
    writer = std::thread([this] { writerLoop(); });
    const int bars = countInBars.load();
    if (bars > 0) {
        // Count-in: clicks on the metronome grid, no capture and a frozen playhead; the callback
        // flips recording+playing on when the count runs out, so the take still aligns to the
        // timeline position where recording began.
        const double frames = bars * metroBeats.load() * 60.0 * sr / metroBpm.load();
        playing = false;
        recording = false;
        ciReset = true;
        countLeft.store(std::max<int64_t>(1, std::llround(frames)), std::memory_order_release);
    } else {
        recording = true;  // publish after all state above
        playing = true;    // overdub: transport starts from the current playhead
    }
    return true;
}

// Timeline compensation for this take, in frames (take starts at recStart - compensation).
// Preferred: stream timestamps (see takeCompensationFrames in Mix.h). Fallbacks: the streams'
// reported latencies, then a buffer-size estimate. A calibration override replaces the base;
// the user's manual offset is added last. Runs on the writer thread, never in the callback.
int64_t AudioEngine::computeCompensationFrames() {
    const int sr = rate.load();
    double base = -1;
    {
        std::lock_guard<std::mutex> lg(lifeMutex);
        if (outStream && inStream && sr > 0) {
            auto to = outStream->getTimestamp(CLOCK_MONOTONIC);
            auto ti = inStream->getTimestamp(CLOCK_MONOTONIC);
            if (to && ti) {
                const double c = takeCompensationFrames(
                    recW0.load(), recR0.load(), StreamTs{to.value().position, to.value().timestamp},
                    StreamTs{ti.value().position, ti.value().timestamp}, sr);
                // sanity: a real round trip is positive and well under a second
                if (std::isfinite(c) && c >= 0 && c < sr) base = c;
                else LOGI("timestamp compensation %.1f frames rejected", c);
            }
            if (base < 0) {
                const double ms = reportedLatencyMsLocked();
                if (ms >= 0) base = ms * sr / 1000.0;
                else base = outStream->getBufferSizeInFrames() + inStream->getFramesPerBurst();
            }
        }
    }
    if (base < 0) base = 0;
    const int ov = latencyOverride.load();
    if (ov >= 0) base = ov;  // calibration measured the true loopback: it wins over estimates
    base += manualOffsetMs.load() * sr / 1000.0;
    const int64_t c = std::llround(base);
    LOGI("take compensation = %lld frames (%.2f ms) [override=%d manual=%.1fms]", static_cast<long long>(c),
         1000.0 * c / std::max(1, sr), ov, manualOffsetMs.load());
    return c;
}

void AudioEngine::writerLoop() {
    std::vector<float> buf(4096);
    int64_t toDrop = -1;  // leading frames to discard so the take stays aligned (see stopRecording)
    for (;;) {
        size_t n = ring.pop(buf.data(), buf.size());
        if (n == 0) {
            if (!writerRun.load()) break;
            std::this_thread::sleep_for(5ms);
            continue;
        }
        if (toDrop < 0) {
            // recStart/recW0/recR0 were published by the callback before the first push.
            const int64_t comp = computeCompensationFrames();
            recComp.store(comp);
            lastComp.store(comp);
            toDrop = std::max<int64_t>(0, comp - recStart.load());
        }
        size_t skip = static_cast<size_t>(std::min<int64_t>(toDrop, n));
        toDrop -= skip;
        if (n > skip) {
            fwrite(buf.data() + skip, sizeof(float), n - skip, wav);
            wavFrames += n - skip;
        }
    }
}

int64_t AudioEngine::stopRecording() {
    std::lock_guard<std::mutex> g(recMutex);
    if (!wav) return -1;
    countLeft = 0;
    recording = false;
    playing = false;
    std::this_thread::sleep_for(30ms);  // let an in-flight callback finish its last push
    writerRun = false;
    if (writer.joinable()) writer.join();
    fseek(wav, 0, SEEK_SET);
    writeWavHeader(wav, rate.load(), wavFrames * sizeof(float));
    bool ok = fclose(wav) == 0;
    wav = nullptr;
    int64_t start = recStart.load();
    if (!ok || start < 0) return -1;
    // If compensation exceeds the start position, the writer already dropped the excess -> 0.
    return std::max<int64_t>(0, start - recComp.load());
}

// ---------------------------------------------------------------- calibration

int AudioEngine::calibrate() {
    std::lock_guard<std::mutex> g(recMutex);
    if (rate.load() == 0 || playing || wav) return -1;
    calOut = 0;
    calInCount = 0;
    cal.store(1, std::memory_order_release);
    for (int i = 0; i < 400 && cal.load(std::memory_order_acquire) != 2; i++)
        std::this_thread::sleep_for(10ms);
    bool done = cal.load(std::memory_order_acquire) == 2;
    cal.store(0);
    if (!done) return -1;
    return findClickOffset(calIn.data(), calInCount, calClick.data(), static_cast<int>(calClick.size()));
}

// ---------------------------------------------------------------- audio callback
// Real-time: no allocation, locks, logging or JNI below this line.

// Shared by the live callback and renderMix so both produce the same mix.
// `rtArr` holds the per-track FX chains/ramps; `live` additionally publishes peaks.
// A track's FxChain is skipped for a sub-block when no clip overlaps it and its tail timer (3 s
// after the last clip sample when delay/reverb is on, 0.3 s for other stages) has expired.
void AudioEngine::mixTracks(float* out, const Seg* segs, int nSeg, const ClipTable* const* tabs, TrackRt* rtArr,
                            bool live) {
    const int nt = numTracks.load(std::memory_order_acquire);
    const int sr = rate.load(std::memory_order_relaxed);
    bool anySolo = false;
    for (int t = 0; t < nt; t++) anySolo |= tracks[t].solo.load(std::memory_order_relaxed);
    float mono[FxChain::kBlock], L[FxChain::kBlock], R[FxChain::kBlock];
    for (int t = 0; t < nt; t++) {
        Track& tr = tracks[t];
        if (tr.mute.load(std::memory_order_relaxed)) continue;
        if (anySolo && !tr.solo.load(std::memory_order_relaxed)) continue;
        const ClipTable& tab = *tabs[t];
        TrackRt& r = rtArr[t];
        if (tab.n == 0 && r.tailLeft <= 0) continue;
        const int64_t tailN = static_cast<int64_t>(FxChain::tailSeconds(tr.params) * static_cast<float>(sr));
        const float g = tr.gain.load(std::memory_order_relaxed);
        float kt[4];
        panCoefs(tr.pan.load(std::memory_order_relaxed), g, kt);
        float peak = 0.f;
        for (int s = 0; s < nSeg; s++) {
            for (int so = 0; so < segs[s].n; so += FxChain::kBlock) {
                const int m = std::min(FxChain::kBlock, segs[s].n - so);
                const int64_t bs = segs[s].pos + so;
                const int o0 = segs[s].off + so;
                const bool any = mixClipsInto(tab.c, tab.n, bs, m, fadeFrames, mono);
                if (any) r.tailLeft = tailN;
                else if (r.tailLeft > 0) r.tailLeft -= m;  // silence in, let the tail ring out
                else continue;                              // outside every clip and nothing can ring
                r.fx.process(mono, L, R, m, tr.params);
                if (!r.ramped) { std::memcpy(r.k, kt, sizeof kt); r.ramped = true; }
                float dk[4];
                for (int j = 0; j < 4; j++) dk[j] = (kt[j] - r.k[j]) / m;
                for (int i = 0; i < m; i++) {
                    for (int j = 0; j < 4; j++) r.k[j] += dk[j];
                    const float M = 0.5f * (L[i] + R[i]), S = 0.5f * (L[i] - R[i]);
                    const float sl = r.k[0] * M + r.k[1] * S, sr2 = r.k[2] * M + r.k[3] * S;
                    out[2 * (o0 + i)] += sl;
                    out[2 * (o0 + i) + 1] += sr2;
                    peak = std::max(peak, std::max(std::fabs(sl), std::fabs(sr2)));
                }
                std::memcpy(r.k, kt, sizeof kt);
            }
        }
        if (live && peak > 0.f) atomicMax(tr.peak, peak);
    }
}

// Click on the timeline beat grid: beat k starts at round(k * 60/bpm * rate).
void AudioEngine::renderMetronome(float* out, int n, int64_t ph) {
    const int sr = rate.load(std::memory_order_relaxed);
    const double period = 60.0 * sr / metroBpm.load(std::memory_order_relaxed);
    const int bpb = metroBeats.load(std::memory_order_relaxed);
    const float vol = metroVol.load(std::memory_order_relaxed);
    int64_t k = static_cast<int64_t>(std::ceil(static_cast<double>(ph) / period - 1e-9));
    int64_t next = std::llround(k * period);
    while (next < ph) next = std::llround(++k * period);
    for (int i = 0; i < n; i++) {
        if (ph + i == next) {  // trigger
            const bool accent = (k % bpb) == 0;
            clickW = 2.f * 3.14159265f * (accent ? 1500.f : 1000.f) / sr;
            clickPhase = 0.f;
            clickEnv = 1.f;
            clickLeft = static_cast<int>(0.015f * sr);
            next = std::llround(++k * period);
        }
        if (clickLeft > 0) {
            const float s = std::sin(clickPhase) * clickEnv * vol;
            clickPhase += clickW;
            clickEnv *= clickDecay;
            clickLeft--;
            out[2 * i] += s;
            out[2 * i + 1] += s;
        }
    }
}

// Output-driven full duplex: read whatever input is ready (non-blocking), drop backlog beyond one
// callback so monitoring latency can't creep up, and ALWAYS render the tracks — an input error
// just means "no input this block", never a stopped (silent) output.
oboe::DataCallbackResult AudioEngine::onAudioReady(oboe::AudioStream* s, void* audioData, int32_t numFrames) {
    std::memset(audioData, 0, static_cast<size_t>(numFrames) * static_cast<size_t>(s->getBytesPerFrame()));
    int got = 0;
    oboe::AudioStream* in = getInputStream();
    const int cap = std::min(numFrames, scratchFrames);
    if (in && cap > 0 && !inRaw.empty()) {
        auto av = in->getAvailableFrames();
        if (av) {
            int extra = av.value() - 2 * cap;  // stale backlog: discard so we stay close to real time
            while (extra > 0) {
                auto d = in->read(inRaw.data(), std::min(extra, cap), 0);
                if (!d || d.value() <= 0) break;
                extra -= d.value();
            }
            auto r = in->read(inRaw.data(), cap, 0);
            if (r) got = r.value();
        }
    }
    return onBothStreamsReady(inRaw.data(), got, audioData, numFrames);
}

// Wraps the float render with sample-format conversion (I16 streams) and load measurement.
oboe::DataCallbackResult AudioEngine::onBothStreamsReady(const void* inData, int nIn, void* outData, int nOut) {
    const int64_t t0 = nowNs();
    cbCount.fetch_add(1, std::memory_order_relaxed);

    // Adopt clip tables published since the last block (double-buffer swap; see publishLocked).
    for (int t = 0; t < kMaxTracks; t++) {
        Track& tr = tracks[t];
        if (tr.pending.load(std::memory_order_acquire)) {
            tr.active.store(1 - tr.active.load(std::memory_order_relaxed), std::memory_order_release);
            tr.pending.store(false, std::memory_order_release);
        }
    }
    if (nOut <= 0 || nOut > scratchFrames || nIn > scratchFrames) return oboe::DataCallbackResult::Continue;

    const float* in = nullptr;
    if (nIn > 0) {
        if (inFloat) in = static_cast<const float*>(inData);
        else {
            const int16_t* s = static_cast<const int16_t*>(inData);
            float* d = inScratch.data();
            for (int i = 0; i < nIn; i++) d[i] = i16ToFloat(s[i]);
            in = d;
        }
    }
    float* out;
    if (outFloat) out = static_cast<float*>(outData);  // already zeroed by FullDuplexStream
    else { out = outScratch.data(); std::memset(out, 0, sizeof(float) * 2 * static_cast<size_t>(nOut)); }

    renderBlock(in, nIn, out, nOut);

    if (!outFloat) {
        int16_t* o = static_cast<int16_t*>(outData);
        for (int i = 0; i < 2 * nOut; i++) o[i] = floatToI16(out[i]);
    }
    const float budgetNs = 1e9f * static_cast<float>(nOut) / static_cast<float>(std::max(1, rate.load(std::memory_order_relaxed)));
    const float used = static_cast<float>(nowNs() - t0) / budgetNs;
    cbLoad.store(0.95f * cbLoad.load(std::memory_order_relaxed) + 0.05f * used, std::memory_order_relaxed);
    return oboe::DataCallbackResult::Continue;
}

void AudioEngine::renderBlock(const float* in, int nIn, float* out, int nOut) {
    if (cal.load(std::memory_order_acquire) == 1) {  // loopback measurement: click out, capture in
        const int clickLen = static_cast<int>(calClick.size());
        for (int i = 0; i < nOut && calOut + i < clickLen; i++)
            out[2 * i] = out[2 * i + 1] = calClick[calOut + i];
        calOut += nOut;
        const int cap = static_cast<int>(calIn.size());
        for (int i = 0; i < nIn && calInCount < cap; i++) calIn[calInCount++] = in[i];
        if (calInCount >= cap) cal.store(2, std::memory_order_release);
        return;
    }

    int64_t ph = playhead.load(std::memory_order_relaxed);
    const int64_t sk = seekTo.exchange(kNoSeek, std::memory_order_acq_rel);
    if (sk != kNoSeek) { ph = sk; playhead.store(sk, std::memory_order_relaxed); fxFlush.store(true); }
    const bool isPlaying = playing.load(std::memory_order_acquire);
    const bool rec = recording.load(std::memory_order_acquire);
    const int64_t countdown = countLeft.load(std::memory_order_acquire);

    if (fxFlush.exchange(false)) {
        const int nt = numTracks.load(std::memory_order_acquire);
        for (int t = 0; t < nt; t++) { rt[t].fx.flush(tracks[t].params); rt[t].ramped = false; rt[t].tailLeft = 0; }
        clickLeft = 0;
    }

    // Input first (lowest monitoring delay): gain -> (record dry | tuner | monitor through the input
    // track's chain), one block at a time.
    if (nIn > 0 && in) {
        const bool mon = monitoring.load(std::memory_order_relaxed);
        const bool tun = tunerOn.load(std::memory_order_relaxed);
        const int it = inputTrack.load(std::memory_order_relaxed);
        const float gT = inputGain.load(std::memory_order_relaxed);
        if (rec && recStart.load(std::memory_order_relaxed) < 0) {
            // First captured block: snapshot where the output and input streams were (see Mix.h).
            // getFramesWritten/Read only read AAudio's shared counters (once per take).
            recW0.store(getOutputStream()->getFramesWritten(), std::memory_order_relaxed);
            recR0.store(getInputStream()->getFramesRead() - nIn, std::memory_order_relaxed);
            recStart.store(ph, std::memory_order_release);
        }
        float peak = 0.f;
        const bool nr = nrOn.load(std::memory_order_relaxed);
        const int srIn = std::max(1, rate.load(std::memory_order_relaxed));
        const float hpA = 1.f / (1.f + 6.2831853f * 80.f / static_cast<float>(srIn));  // 80 Hz one-pole HPF
        for (int off = 0; off < nIn; off += FxChain::kBlock) {
            const int m = std::min(FxChain::kBlock, nIn - off);
            const float step = (gT - inGainCur) / m;
            for (int i = 0; i < m; i++) {
                inGainCur += step;
                float v = in[off + i] * inGainCur;
                if (nr) v = cleanInput(v, hpA);
                inBuf[i] = v;
                const float a = std::fabs(v);
                peak = std::max(peak, a);
                lpMax = std::max(lpMax, a);
                if (++lpCnt >= 256) { peakRing.push(&lpMax, 1); lpMax = 0.f; lpCnt = 0; }
            }
            inGainCur = gT;
            if (rec) ring.push(inBuf, static_cast<size_t>(m));  // dry: FX stay adjustable later
            if (tun) {
                uint64_t tp = tunerPos.load(std::memory_order_relaxed);
                for (int i = 0; i < m; i++) tunerRing[(tp + i) % kTunerRing].store(inBuf[i], std::memory_order_relaxed);
                tunerPos.store(tp + m, std::memory_order_release);
            }
            if (mon && off < nOut) {
                const int mm = std::min(m, nOut - off);
                const float *l = inBuf, *r = inBuf;
                if (it >= 0) {
                    inputChain.process(inBuf, monL, monR, mm, tracks[it].params);
                    l = monL; r = monR;
                }
                for (int i = 0; i < mm; i++) {
                    out[2 * (off + i)] += l[i];
                    out[2 * (off + i) + 1] += r[i];
                }
            }
        }
        atomicMax(inPeak, peak);
    }

    if (countdown > 0) {  // count-in: clicks only; the playhead stays put until recording starts
        if (ciReset.exchange(false)) { ciPos = 0; clickLeft = 0; }
        renderMetronome(out, nOut, ciPos);
        ciPos += nOut;
        if (countdown - nOut <= 0) {
            countLeft.store(0, std::memory_order_release);
            fxFlush.store(true);
            recording.store(true, std::memory_order_release);  // capture + transport begin next block
            playing.store(true, std::memory_order_release);
        } else {
            countLeft.store(countdown - nOut, std::memory_order_release);
        }
    } else if (isPlaying) {
        Seg segs[kMaxSegs];
        int64_t next = ph;
        const bool loop = loopOn.load(std::memory_order_relaxed) && !rec;  // no wrap while recording
        const int ns = planSegments(ph, nOut, loop, loopS.load(std::memory_order_relaxed),
                                    loopE.load(std::memory_order_relaxed), segs, &next);
        const ClipTable* tp[kMaxTracks];
        for (int t = 0; t < kMaxTracks; t++) {
            const Track& tr = tracks[t];
            tp[t] = &tr.tab[tr.active.load(std::memory_order_acquire)];
        }
        mixTracks(out, segs, ns, tp, rt, true);
        if (metroOn.load(std::memory_order_relaxed))
            for (int s = 0; s < ns; s++) renderMetronome(out + 2 * segs[s].off, segs[s].n, segs[s].pos);
        playhead.store(next, std::memory_order_relaxed);
    }

    limiter.process(out, nOut);
}

// ---------------------------------------------------------------- tuner / offline render (non-realtime)

void AudioEngine::setTuner(bool on) {
    if (on) tunerPos.store(0, std::memory_order_release);  // forget stale samples
    tunerOn = on;
}

float AudioEngine::tunerHz() {
    const int sr = rate.load();
    const uint64_t pos = tunerPos.load(std::memory_order_acquire);
    if (sr == 0 || pos < kTunerWin) return 0.f;
    // shortcut: racy snapshot; the callback may overwrite the oldest samples mid-copy (the ring is
    // 2x the window, so this needs the writer to lap us). Worst case is one garbage reading.
    std::vector<float> x(kTunerWin);
    for (int i = 0; i < kTunerWin; i++)
        x[i] = tunerRing[(pos - kTunerWin + i) % kTunerRing].load(std::memory_order_relaxed);
    return yinPitch(x.data(), kTunerWin, sr);
}

bool AudioEngine::renderMix(const std::string& path, int64_t total) {
    const int sr = rate.load();
    if (sr == 0 || total < 0) return false;
    // Snapshot the current clip tables (newest published version) and keep their buffers alive.
    renderGuard.fetch_add(1);
    struct Guard { std::atomic<int>& g; ~Guard() { g.fetch_sub(1); } } guard{renderGuard};
    std::vector<ClipTable> snap(kMaxTracks);
    {
        std::lock_guard<std::mutex> g(edMutex);
        for (int t = 0; t < kMaxTracks; t++) {
            const Track& tr = tracks[t];
            const int a = tr.active.load(std::memory_order_acquire);
            snap[t] = tr.tab[tr.pending.load(std::memory_order_acquire) ? 1 - a : a];
        }
    }
    const ClipTable* tp[kMaxTracks];
    for (int t = 0; t < kMaxTracks; t++) tp[t] = &snap[t];
    const int nt = numTracks.load(std::memory_order_acquire);
    std::vector<TrackRt> fresh(kMaxTracks);  // fresh DSP state; the live chains are untouched
    for (int t = 0; t < nt; t++) fresh[t].fx.prepare(sr);
    FILE* f = fopen(path.c_str(), "wb");
    if (!f) { LOGE("cannot open %s", path.c_str()); return false; }
    uint8_t h[44];
    auto put32 = [&](int o, uint32_t v) { for (int i = 0; i < 4; i++) h[o + i] = (v >> (8 * i)) & 0xff; };
    auto put16 = [&](int o, uint16_t v) { h[o] = v & 0xff; h[o + 1] = v >> 8; };
    const uint32_t bytes = static_cast<uint32_t>(total * 4);
    memcpy(h, "RIFF", 4); put32(4, 36 + bytes);
    memcpy(h + 8, "WAVEfmt ", 8);
    put32(16, 16); put16(20, 1); put16(22, 2); put32(24, sr); put32(28, sr * 4); put16(32, 4); put16(34, 16);
    memcpy(h + 36, "data", 4); put32(40, bytes);
    bool ok = fwrite(h, 1, sizeof(h), f) == sizeof(h);
    float mix[2 * FxChain::kBlock];
    int16_t pcm[2 * FxChain::kBlock];
    MasterLimiter lim;
    for (int64_t pos = 0; ok && pos < total; pos += FxChain::kBlock) {
        const int m = static_cast<int>(std::min<int64_t>(FxChain::kBlock, total - pos));
        std::memset(mix, 0, sizeof(float) * 2 * m);
        const Seg seg{pos, 0, m};
        mixTracks(mix, &seg, 1, tp, fresh.data(), false);
        lim.process(mix, m);
        for (int i = 0; i < 2 * m; i++) pcm[i] = floatToI16(mix[i]);
        ok = fwrite(pcm, sizeof(int16_t), 2 * m, f) == static_cast<size_t>(2 * m);
    }
    ok = (fclose(f) == 0) && ok;
    return ok;
}
