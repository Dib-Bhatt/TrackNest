#include <jni.h>

#include <algorithm>
#include <memory>
#include <string>
#include <utility>
#include <vector>

#include "AudioEngine.h"
#include "Dsp.h"

namespace {
// shared_ptr because the engine hands shared_from_this() to Oboe as callback owner.
AudioEngine& eng() {
    static std::shared_ptr<AudioEngine> e = std::make_shared<AudioEngine>();
    return *e;
}
}  // namespace

#define JNI(ret, name, ...) \
    extern "C" JNIEXPORT ret JNICALL Java_com_tracknest_app_EngineBridge_##name(JNIEnv* env, jobject, ##__VA_ARGS__)

JNI(jstring, nativeVersion) {
    std::string s = std::string("tracknest-engine 1 (oboe ") + oboe::getVersionText() + ")";
    return env->NewStringUTF(s.c_str());
}
JNI(jboolean, start) { return eng().startEngine(); }
JNI(void, stop) { eng().stopEngine(); }
JNI(jboolean, restart) { return eng().restartEngine(); }
JNI(jint, sampleRate) { return eng().sampleRate(); }
JNI(void, clearTracks) { eng().clearTracks(); }
JNI(void, setTrack, jint index, jfloatArray mono, jlong startFrame) {
    jsize n = env->GetArrayLength(mono);
    jfloat* p = env->GetFloatArrayElements(mono, nullptr);
    if (!p) return;
    eng().setTrack(index, p, static_cast<size_t>(n), startFrame);
    env->ReleaseFloatArrayElements(mono, p, JNI_ABORT);
}
JNI(void, setTrackGain, jint i, jfloat g) { eng().setTrackGain(i, g); }
JNI(void, setTrackMute, jint i, jboolean m) { eng().setTrackMute(i, m); }
JNI(void, setTrackSolo, jint i, jboolean s) { eng().setTrackSolo(i, s); }
JNI(void, setTrackPan, jint i, jfloat pan) { eng().setTrackPan(i, pan); }
JNI(void, setTrackParam, jint i, jint param, jfloat v) { eng().setTrackParam(i, param, v); }
JNI(void, setInputTrack, jint i) { eng().setInputTrack(i); }
JNI(void, setInputGain, jfloat g) { eng().setInputGain(g); }
JNI(void, setInputDevice, jint id) { eng().setInputDevice(id); }
JNI(void, setNoiseReduction, jboolean on) { eng().setNoiseReduction(on); }
JNI(jfloat, inputPeak) { return eng().inputPeak(); }
JNI(jfloat, trackPeak, jint i) { return eng().trackPeak(i); }
JNI(void, setMetronome, jboolean on, jfloat bpm, jint beats) { eng().setMetronome(on, bpm, beats); }
JNI(void, setMetronomeVolume, jfloat v) { eng().setMetronomeVolume(v); }
JNI(void, setTuner, jboolean on) { eng().setTuner(on); }
JNI(jfloat, tunerHz) { return eng().tunerHz(); }
JNI(jboolean, renderMix, jstring path, jlong total) {
    const char* c = env->GetStringUTFChars(path, nullptr);
    if (!c) return JNI_FALSE;
    bool ok = eng().renderMix(c, total);
    env->ReleaseStringUTFChars(path, c);
    return ok;
}
JNI(void, play, jlong from) { eng().play(from); }
JNI(void, pause) { eng().pause(); }
JNI(jlong, positionFrames) { return eng().positionFrames(); }
JNI(jboolean, isPlaying) { return eng().isPlaying(); }
JNI(jboolean, startRecording, jstring path) {
    const char* c = env->GetStringUTFChars(path, nullptr);
    if (!c) return JNI_FALSE;
    bool ok = eng().startRecording(c);
    env->ReleaseStringUTFChars(path, c);
    return ok;
}
JNI(jlong, stopRecording) { return eng().stopRecording(); }
JNI(void, setMonitoring, jboolean on) { eng().setMonitoring(on); }
JNI(jint, roundTripLatencyFrames) { return eng().roundTripLatencyFrames(); }
JNI(jdouble, reportedLatencyMs) { return eng().reportedLatencyMs(); }
JNI(void, setLatencyOverrideFrames, jint f) { eng().setLatencyOverrideFrames(f); }
JNI(jint, calibrate) { return eng().calibrate(); }
JNI(jint, xrunCount) { return eng().xrunCount(); }
JNI(jboolean, dspSelfTest) { return dspSelfTest(); }

// ---- engine v2: audio path, clips, transport, live peaks ----
JNI(jstring, probeConfigs) {
    std::string s = eng().probeConfigs();
    return env->NewStringUTF(s.c_str());
}
JNI(void, setPreferredConfig, jint code) { eng().setPreferredConfig(code); }
JNI(jint, activeConfig) { return eng().activeConfig(); }
JNI(jfloat, callbackLoad) { return eng().callbackLoad(); }
JNI(jdouble, monitorLatencyMs) { return eng().monitorLatencyMs(); }
JNI(void, setManualOffsetMs, jfloat ms) { eng().setManualOffsetMs(ms); }
JNI(jlong, lastTakeCompensationFrames) { return eng().lastTakeCompensationFrames(); }

JNI(void, loadBuffer, jint id, jfloatArray mono) {
    jsize n = env->GetArrayLength(mono);
    jfloat* p = env->GetFloatArrayElements(mono, nullptr);
    if (!p) return;
    eng().loadBuffer(id, p, static_cast<size_t>(n));
    env->ReleaseFloatArrayElements(mono, p, JNI_ABORT);
}
JNI(void, freeBuffer, jint id) { eng().freeBuffer(id); }
JNI(void, setTrackClips, jint track, jintArray bufIds, jlongArray starts, jlongArray offsets, jlongArray lengths) {
    jsize n = std::min({env->GetArrayLength(bufIds), env->GetArrayLength(starts), env->GetArrayLength(offsets),
                        env->GetArrayLength(lengths)});
    std::vector<int> ids(static_cast<size_t>(n));
    std::vector<int64_t> st(static_cast<size_t>(n)), of(static_cast<size_t>(n)), ln(static_cast<size_t>(n));
    if (n > 0) {
        env->GetIntArrayRegion(bufIds, 0, n, ids.data());
        auto copy = [&](jlongArray arr, std::vector<int64_t>& dst) {
            std::vector<jlong> tmp(static_cast<size_t>(n));
            env->GetLongArrayRegion(arr, 0, n, tmp.data());
            for (size_t i = 0; i < tmp.size(); i++) dst[i] = tmp[i];
        };
        copy(starts, st);
        copy(offsets, of);
        copy(lengths, ln);
    }
    eng().setTrackClips(track, ids.data(), st.data(), of.data(), ln.data(), static_cast<int>(n));
}
JNI(void, setTrackClipFades, jint track, jintArray fadeIn, jintArray fadeOut) {
    jsize n = std::min(env->GetArrayLength(fadeIn), env->GetArrayLength(fadeOut));
    std::vector<int> fi(static_cast<size_t>(n) + 1), fo(static_cast<size_t>(n) + 1);
    if (n > 0) {
        env->GetIntArrayRegion(fadeIn, 0, n, fi.data());
        env->GetIntArrayRegion(fadeOut, 0, n, fo.data());
    }
    eng().setTrackClipFades(track, fi.data(), fo.data(), static_cast<int>(n));
}
JNI(void, setTrackCount, jint n) { eng().setTrackCount(n); }
JNI(void, seek, jlong frame) { eng().seek(frame); }
JNI(void, setLoop, jboolean on, jlong s, jlong e) { eng().setLoop(on, s, e); }
JNI(void, setCountIn, jint bars) { eng().setCountIn(bars); }
JNI(jint, livePeaks, jfloatArray dst) {
    const jsize cap = env->GetArrayLength(dst);
    float tmp[512];
    jsize total = 0;
    while (total < cap) {
        const int n = eng().livePeaks(tmp, std::min<jsize>(512, cap - total));
        if (n <= 0) break;
        env->SetFloatArrayRegion(dst, total, n, tmp);
        total += n;
    }
    return total;
}
// BLEND is FxParam id 27, so the Kotlin UI/presets can also set it via setTrackParam (persisted in Track.fx).
JNI(void, setTrackBlend, jint i, jfloat blend) { eng().setTrackParam(i, FxParam::BLEND, blend); }
