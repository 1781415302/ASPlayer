#include <jni.h>
#include "engine.h"

extern "C" JNIEXPORT jlong JNICALL
Java_app_asplayer_NightProcessor_create(JNIEnv*, jobject, jint rate, jint channels) {
    return reinterpret_cast<jlong>(new Engine(rate, channels));
}

extern "C" JNIEXPORT void JNICALL
Java_app_asplayer_NightProcessor_destroy(JNIEnv*, jobject, jlong ptr) {
    delete reinterpret_cast<Engine*>(ptr);
}

extern "C" JNIEXPORT jint JNICALL
Java_app_asplayer_NightProcessor_render(JNIEnv* env, jobject, jlong ptr,
        jobject input, jint offset, jint frames, jobject output,
        jint mode, jint noise, jint hum, jint bass, jint sample, jint ceiling) {
    auto* engine = reinterpret_cast<Engine*>(ptr);
    auto* out = static_cast<int16_t*>(env->GetDirectBufferAddress(output));
    if (!input) return engine->drain(out);
    auto* in = static_cast<int16_t*>(env->GetDirectBufferAddress(input)) + offset / 2;
    int size = engine->process(in, frames, out, {mode, noise, hum, bass, sample, ceiling});
    return (engine->sampleProgress() << 24) | size;
}
