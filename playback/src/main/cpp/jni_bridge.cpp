#include <jni.h>
#include <string>
#include "synth_engine.h"

using piano::SynthEngine;

static SynthEngine* engine(jlong h) { return reinterpret_cast<SynthEngine*>(h); }

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_pianotrainer_playback_NativeSynth_nativeCreate(JNIEnv* env, jobject, jstring sf2Path) {
    const char* p = env->GetStringUTFChars(sf2Path, nullptr);
    auto* e = new SynthEngine();
    bool ok = e->loadSoundFont(p) && e->start();
    env->ReleaseStringUTFChars(sf2Path, p);
    if (!ok) { delete e; return 0; }
    return reinterpret_cast<jlong>(e);
}

JNIEXPORT void JNICALL
Java_com_pianotrainer_playback_NativeSynth_nativeDestroy(JNIEnv*, jobject, jlong h) { delete engine(h); }

JNIEXPORT void JNICALL
Java_com_pianotrainer_playback_NativeSynth_nativeSetEvents(JNIEnv* env, jobject, jlong h,
                                                        jdoubleArray times, jintArray packed, jdouble lengthMs) {
    const jsize n = env->GetArrayLength(times);
    std::vector<piano::Event> events(n);
    jdouble* t = env->GetDoubleArrayElements(times, nullptr);
    jint* p = env->GetIntArrayElements(packed, nullptr);
    for (jsize i = 0; i < n; ++i) {
        const uint32_t v = static_cast<uint32_t>(p[i]);
        events[i] = {t[i], (uint8_t) (v >> 24), (uint8_t) ((v >> 16) & 0xFF), (uint8_t) ((v >> 8) & 0xFF), (uint8_t) (v & 0xFF)};
    }
    env->ReleaseDoubleArrayElements(times, t, JNI_ABORT);
    env->ReleaseIntArrayElements(packed, p, JNI_ABORT);
    engine(h)->setEvents(std::move(events), lengthMs);
}

JNIEXPORT void JNICALL Java_com_pianotrainer_playback_NativeSynth_nativePlay(JNIEnv*, jobject, jlong h) { engine(h)->play(); }
JNIEXPORT void JNICALL Java_com_pianotrainer_playback_NativeSynth_nativePause(JNIEnv*, jobject, jlong h) { engine(h)->pause(); }
JNIEXPORT void JNICALL Java_com_pianotrainer_playback_NativeSynth_nativeSeek(JNIEnv*, jobject, jlong h, jdouble ms) { engine(h)->seek(ms); }
JNIEXPORT void JNICALL Java_com_pianotrainer_playback_NativeSynth_nativeSetSpeed(JNIEnv*, jobject, jlong h, jfloat s) { engine(h)->setSpeed(s); }
JNIEXPORT void JNICALL Java_com_pianotrainer_playback_NativeSynth_nativeSetMuteMask(JNIEnv*, jobject, jlong h, jint m) { engine(h)->setMuteMask(m); }
JNIEXPORT void JNICALL Java_com_pianotrainer_playback_NativeSynth_nativeSetMetronome(JNIEnv*, jobject, jlong h, jboolean on) { engine(h)->setMetronome(on); }
JNIEXPORT void JNICALL Java_com_pianotrainer_playback_NativeSynth_nativeSetLoop(JNIEnv*, jobject, jlong h, jdouble a, jdouble b) { engine(h)->setLoop(a, b); }
JNIEXPORT void JNICALL Java_com_pianotrainer_playback_NativeSynth_nativeSetVolume(JNIEnv*, jobject, jlong h, jfloat v) { engine(h)->setVolume(v); }
JNIEXPORT void JNICALL Java_com_pianotrainer_playback_NativeSynth_nativeNoteOn(JNIEnv*, jobject, jlong h, jint ch, jint k, jint v) { engine(h)->liveNoteOn(ch, k, v); }
JNIEXPORT void JNICALL Java_com_pianotrainer_playback_NativeSynth_nativeNoteOff(JNIEnv*, jobject, jlong h, jint ch, jint k) { engine(h)->liveNoteOff(ch, k); }
JNIEXPORT jdouble JNICALL Java_com_pianotrainer_playback_NativeSynth_nativePosition(JNIEnv*, jobject, jlong h) { return engine(h)->positionMs(); }
JNIEXPORT jboolean JNICALL Java_com_pianotrainer_playback_NativeSynth_nativeIsPlaying(JNIEnv*, jobject, jlong h) { return engine(h)->isPlaying(); }
JNIEXPORT jdouble JNICALL Java_com_pianotrainer_playback_NativeSynth_nativeOutputLatency(JNIEnv*, jobject, jlong h) { return engine(h)->outputLatencyMs(); }

JNIEXPORT void JNICALL Java_com_pianotrainer_playback_NativeSynth_nativeClock(JNIEnv* env, jobject, jlong h, jdoubleArray out) {
    double v[4];
    engine(h)->clock(v);
    env->SetDoubleArrayRegion(out, 0, 4, v);
}

JNIEXPORT void JNICALL Java_com_pianotrainer_playback_NativeSynth_nativeSetOutputDevice(JNIEnv*, jobject, jlong h, jint id) { engine(h)->setOutputDevice(id); }
JNIEXPORT void JNICALL Java_com_pianotrainer_playback_NativeSynth_nativeSetWaitGate(JNIEnv*, jobject, jlong h, jdouble ms) { engine(h)->setWaitGate(ms); }
JNIEXPORT void JNICALL Java_com_pianotrainer_playback_NativeSynth_nativeSetSongMuted(JNIEnv*, jobject, jlong h, jboolean m) { engine(h)->setSongMuted(m); }

JNIEXPORT void JNICALL Java_com_pianotrainer_playback_NativeSynth_nativeSetCountIn(JNIEnv* env, jobject, jlong h,
                                                                                 jdoubleArray times, jbooleanArray accents, jdouble startMs) {
    const jsize n = env->GetArrayLength(times);
    std::vector<double> t(n);
    std::vector<uint8_t> a(n);
    env->GetDoubleArrayRegion(times, 0, n, t.data());
    std::vector<jboolean> ab(n);
    env->GetBooleanArrayRegion(accents, 0, n, ab.data());
    for (jsize i = 0; i < n; ++i) a[i] = ab[i] ? 1 : 0;
    engine(h)->setCountIn(std::move(t), std::move(a), startMs);
}

}  // extern "C"
