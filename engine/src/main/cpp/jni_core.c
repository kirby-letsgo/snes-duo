#include <jni.h>
#include <stdlib.h>
#include <string.h>

#include "host.h"

#define FN(name) Java_com_kirbyletsgo_snesduo_engine_NativeCore_##name

JNIEXPORT jboolean JNICALL FN(load)(JNIEnv *env, jobject thiz, jstring rom, jstring save_dir) {
  (void)thiz;
  const char *rom_c = (*env)->GetStringUTFChars(env, rom, NULL);
  if (!rom_c) return JNI_FALSE; /* OutOfMemoryError pending: no further JNI calls */
  const char *save_c = (*env)->GetStringUTFChars(env, save_dir, NULL);
  bool ok = save_c && sd_core_load(rom_c, save_c);
  (*env)->ReleaseStringUTFChars(env, rom, rom_c);
  if (save_c) (*env)->ReleaseStringUTFChars(env, save_dir, save_c);
  return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL FN(unload)(JNIEnv *env, jobject thiz) {
  (void)env;
  (void)thiz;
  sd_core_unload();
}

JNIEXPORT jboolean JNICALL FN(flushSram)(JNIEnv *env, jobject thiz) {
  (void)env;
  (void)thiz;
  return sd_core_sram_flush() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL FN(sramChanged)(JNIEnv *env, jobject thiz) {
  (void)env;
  (void)thiz;
  return sd_core_sram_changed() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL FN(runFrame)(JNIEnv *env, jobject thiz, jint buttons) {
  (void)env;
  (void)thiz;
  sd_core_run_frame((uint32_t)buttons);
}

JNIEXPORT void JNICALL FN(reset)(JNIEnv *env, jobject thiz) {
  (void)env;
  (void)thiz;
  sd_core_reset();
}

JNIEXPORT jboolean JNICALL FN(copyVideo)(JNIEnv *env, jobject thiz, jobject dst, jintArray size) {
  (void)thiz;
  int w = 0, h = 0;
  const uint32_t *px = sd_core_video(&w, &h);
  if (!px) return JNI_FALSE;
  if (!size || (*env)->GetArrayLength(env, size) < 2) return JNI_FALSE;
  void *out = (*env)->GetDirectBufferAddress(env, dst);
  jlong cap = (*env)->GetDirectBufferCapacity(env, dst);
  size_t bytes = (size_t)w * (size_t)h * 4;
  if (!out || cap < (jlong)bytes) return JNI_FALSE;
  memcpy(out, px, bytes);
  jint wh[2] = {w, h};
  (*env)->SetIntArrayRegion(env, size, 0, 2, wh);
  return JNI_TRUE;
}

JNIEXPORT jdouble JNICALL FN(fps)(JNIEnv *env, jobject thiz) {
  (void)env;
  (void)thiz;
  return sd_core_fps();
}

JNIEXPORT void JNICALL FN(setOutputRate)(JNIEnv *env, jobject thiz, jdouble rate) {
  (void)env;
  (void)thiz;
  sd_core_set_output_rate(rate);
}

JNIEXPORT jint JNICALL FN(readAudio)(JNIEnv *env, jobject thiz, jshortArray out) {
  (void)thiz;
  jsize len = (*env)->GetArrayLength(env, out);
  jshort *buf = (*env)->GetPrimitiveArrayCritical(env, out, NULL);
  if (!buf) return 0;
  size_t n = sd_core_audio_read(buf, (size_t)len / 2);
  (*env)->ReleasePrimitiveArrayCritical(env, out, buf, 0);
  return (jint)n;
}

JNIEXPORT jint JNICALL FN(stateSize)(JNIEnv *env, jobject thiz) {
  (void)env;
  (void)thiz;
  return (jint)sd_core_state_size();
}

/* saveState and loadState run emulation (bsnes's runToSave, System::power), so they work on a
 * native copy rather than holding a critical array region across it. */
JNIEXPORT jboolean JNICALL FN(saveState)(JNIEnv *env, jobject thiz, jbyteArray out) {
  (void)thiz;
  jsize len = (*env)->GetArrayLength(env, out);
  size_t size = sd_core_state_size();
  if (size == 0 || (size_t)len < size) return JNI_FALSE;
  jbyte *buf = malloc(size);
  if (!buf) return JNI_FALSE;
  bool ok = sd_core_state_save(buf, size);
  if (ok) (*env)->SetByteArrayRegion(env, out, 0, (jsize)size, buf);
  free(buf);
  return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL FN(loadState)(JNIEnv *env, jobject thiz, jbyteArray state) {
  (void)thiz;
  jsize len = (*env)->GetArrayLength(env, state);
  if (len <= 0) return JNI_FALSE;
  jbyte *buf = malloc((size_t)len);
  if (!buf) return JNI_FALSE;
  (*env)->GetByteArrayRegion(env, state, 0, len, buf);
  bool ok = sd_core_state_load(buf, (size_t)len);
  free(buf);
  return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL FN(rewindConfigure)(JNIEnv *env, jobject thiz, jlong budget_bytes) {
  (void)env;
  (void)thiz;
  if (budget_bytes < 0) return JNI_FALSE;
  return sd_core_rewind_configure((size_t)budget_bytes) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL FN(rewindCapture)(JNIEnv *env, jobject thiz) {
  (void)env;
  (void)thiz;
  return sd_core_rewind_capture() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL FN(rewindStep)(JNIEnv *env, jobject thiz) {
  (void)env;
  (void)thiz;
  return sd_core_rewind_step() ? JNI_TRUE : JNI_FALSE;
}
