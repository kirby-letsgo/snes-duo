/* JNI for com.kirbyletsgo.snesduo.engine.NativeRa. The client lives in sd_ra.c; this file only
 * converts strings and forwards sd_ra's callbacks to the Kotlin listener.
 *
 * Text from the server goes to Java as UTF-16 (sd_utf8_to_utf16 + NewString), never through
 * NewStringUTF, which needs modified UTF-8. Text from Java (user name, password, token) is copied
 * as standard UTF-8 (GetStringRegion + sd_utf16_to_utf8) and these copies are wiped before free
 * (rcheevos' request buffer and the JVM String are outside our control and aren't wiped).
 * Every thread that calls in is a Java thread (the emulation thread, the "retroachievements"
 * executor), so callbacks find their JNIEnv with GetEnv. */
#include <jni.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "sd_ra.h"
#include "sd_utf.h"
#include "snes_bridge.h"

#define FN(name) Java_com_kirbyletsgo_snesduo_engine_NativeRa_##name
#define ENTRY_FIELDS 9
#define SUMMARY_FIELDS 5

static JavaVM *g_vm;
static jobject g_listener;
static jmethodID g_on_request;
static jmethodID g_on_event;
static jmethodID g_on_log;

static JNIEnv *env_now(void) {
  JNIEnv *env = NULL;
  if (!g_vm || (*g_vm)->GetEnv(g_vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK) return NULL;
  return env;
}

static void wipe(void *p, size_t n) {
  volatile unsigned char *v = p;
  for (size_t i = 0; i < n; i++) v[i] = 0;
}

/* A Java string from UTF-8; NULL for NULL, or on failure (an exception is then pending). */
static jstring new_string(JNIEnv *env, const char *utf8) {
  if (!utf8) return NULL;
  size_t n = strlen(utf8);
  uint16_t *units = malloc(SD_UTF16_MAX_UNITS(n ? n : 1) * sizeof(uint16_t));
  if (!units) return NULL;
  size_t count = sd_utf8_to_utf16(utf8, n, units);
  jstring s = (*env)->NewString(env, units, (jsize)count);
  free(units);
  return s;
}

static void drop(JNIEnv *env, jobject ref) {
  if (ref) (*env)->DeleteLocalRef(env, ref);
}

/* new_string, unless a Java exception is already pending (then no JNI call is made). */
static jstring next_string(JNIEnv *env, const char *utf8) {
  return (*env)->ExceptionCheck(env) ? NULL : new_string(env, utf8);
}

/* A NUL-terminated standard-UTF-8 copy of [s] (its length in *len) that the caller wipes and
 * frees with free_secret; NULL on failure. */
static char *utf8_copy(JNIEnv *env, jstring s, size_t *len) {
  *len = 0;
  jsize chars = (*env)->GetStringLength(env, s);
  size_t unit_bytes = ((size_t)chars + 1) * sizeof(jchar);
  jchar *units = malloc(unit_bytes);
  char *out = units ? malloc(SD_UTF8_MAX_BYTES(chars) + 1) : NULL;
  if (out) {
    (*env)->GetStringRegion(env, s, 0, chars, units);
    *len = sd_utf16_to_utf8(units, (size_t)chars, out);
    out[*len] = '\0';
  }
  if (units) {
    wipe(units, unit_bytes);
    free(units);
  }
  return out;
}

static void free_secret(char *p, size_t len) {
  if (!p) return;
  wipe(p, len + 1);
  free(p);
}

static bool on_request(void *ctx, uint32_t id, const char *url, const char *post_data,
                       const char *content_type) {
  (void)ctx;
  JNIEnv *env = env_now();
  if (!env || !g_listener) return false;
  jstring u = next_string(env, url);
  jstring p = next_string(env, post_data);
  jstring t = next_string(env, content_type);
  /* A failed conversion must never turn a POST into a GET (post_data present, p NULL). */
  bool complete = u && (p || !post_data) && (t || !content_type) && !(*env)->ExceptionCheck(env);
  jboolean sent = JNI_FALSE;
  if (complete) sent = (*env)->CallBooleanMethod(env, g_listener, g_on_request, (jint)id, u, p, t);
  bool ok = sent == JNI_TRUE && !(*env)->ExceptionCheck(env);
  (*env)->ExceptionClear(env);
  drop(env, u);
  drop(env, p);
  drop(env, t);
  return ok;
}

static void on_event(void *ctx, const struct sd_ra_event *e) {
  (void)ctx;
  JNIEnv *env = env_now();
  if (!env || !g_listener) return;
  jstring a = next_string(env, e->text1);
  jstring b = next_string(env, e->text2);
  jstring c = next_string(env, e->text3);
  if (!(*env)->ExceptionCheck(env))
    (*env)->CallVoidMethod(env, g_listener, g_on_event, (jint)e->type, (jint)e->id, (jint)e->value,
                           (jint)e->value2, a, b, c);
  (*env)->ExceptionClear(env);
  drop(env, a);
  drop(env, b);
  drop(env, c);
}

static void on_log(void *ctx, const char *message) {
  (void)ctx;
  JNIEnv *env = env_now();
  if (!env || !g_listener) return;
  jstring m = new_string(env, message);
  if (m && !(*env)->ExceptionCheck(env)) (*env)->CallVoidMethod(env, g_listener, g_on_log, m);
  (*env)->ExceptionClear(env);
  drop(env, m);
}

/* Resolves the listener's methods and pins it with a global ref, once per process. Under
 * g_init_lock so concurrent first calls can't both create (and leak) a global ref. The callbacks
 * read these without the lock: they only run inside sd_ra calls, which start after this returned
 * (sd_ra's own lock orders the writes before them), and the values never change again. */
static pthread_mutex_t g_init_lock = PTHREAD_MUTEX_INITIALIZER;

static bool bind_listener(JNIEnv *env, jobject listener) {
  pthread_mutex_lock(&g_init_lock);
  bool ok = g_listener != NULL;
  if (!ok) {
    jclass cls = (*env)->GetObjectClass(env, listener);
    jmethodID on_request = NULL, on_event = NULL, on_log = NULL;
    if (cls) {
      on_request = (*env)->GetMethodID(
          env, cls, "onRequest", "(ILjava/lang/String;Ljava/lang/String;Ljava/lang/String;)Z");
      if (on_request)
        on_event = (*env)->GetMethodID(
            env, cls, "onEvent", "(IIIILjava/lang/String;Ljava/lang/String;Ljava/lang/String;)V");
      if (on_event) on_log = (*env)->GetMethodID(env, cls, "onLog", "(Ljava/lang/String;)V");
      (*env)->DeleteLocalRef(env, cls);
    }
    JavaVM *vm = NULL;
    /* No on_log: NoSuchMethodError pending. */
    if (on_log && (*env)->GetJavaVM(env, &vm) == JNI_OK) {
      jobject ref = (*env)->NewGlobalRef(env, listener);
      if (ref) {
        g_vm = vm;
        g_on_request = on_request;
        g_on_event = on_event;
        g_on_log = on_log;
        g_listener = ref;
        ok = true;
      }
    }
  }
  pthread_mutex_unlock(&g_init_lock);
  return ok;
}

JNIEXPORT jboolean JNICALL FN(init)(JNIEnv *env, jobject thiz, jobject listener) {
  (void)thiz;
  if (!bind_listener(env, listener)) return JNI_FALSE;
  struct sd_ra_callbacks callbacks = {NULL, on_request, on_event, on_log, SD_RA_LOG_WARN, NULL};
  return sd_ra_init(&callbacks, sd_mem) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL FN(loginWithPassword)(JNIEnv *env, jobject thiz, jstring user,
                                             jstring password) {
  (void)thiz;
  size_t user_len = 0;
  size_t secret_len = 0;
  char *u = utf8_copy(env, user, &user_len);
  char *p = u ? utf8_copy(env, password, &secret_len) : NULL;
  if (u && p) sd_ra_login_password(u, p);
  free_secret(u, user_len);
  free_secret(p, secret_len);
}

JNIEXPORT void JNICALL FN(loginWithToken)(JNIEnv *env, jobject thiz, jstring user, jstring token) {
  (void)thiz;
  size_t user_len = 0;
  size_t secret_len = 0;
  char *u = utf8_copy(env, user, &user_len);
  char *t = u ? utf8_copy(env, token, &secret_len) : NULL;
  if (u && t) sd_ra_login_token(u, t);
  free_secret(u, user_len);
  free_secret(t, secret_len);
}

JNIEXPORT void JNICALL FN(logout)(JNIEnv *env, jobject thiz) {
  (void)env;
  (void)thiz;
  sd_ra_logout();
}

JNIEXPORT jboolean JNICALL FN(loggedIn)(JNIEnv *env, jobject thiz) {
  (void)env;
  (void)thiz;
  return sd_ra_logged_in() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL FN(loadGame)(JNIEnv *env, jobject thiz, jstring rom_path) {
  (void)thiz;
  const char *path = (*env)->GetStringUTFChars(env, rom_path, NULL); /* an app-internal path */
  if (!path) return JNI_FALSE;
  bool ok = sd_ra_load_game_file(path);
  (*env)->ReleaseStringUTFChars(env, rom_path, path);
  return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL FN(unloadGame)(JNIEnv *env, jobject thiz) {
  (void)env;
  (void)thiz;
  sd_ra_unload_game();
}

JNIEXPORT jboolean JNICALL FN(deliver)(JNIEnv *env, jobject thiz, jint id, jint status,
                                       jbyteArray body) {
  (void)thiz;
  jsize n = body ? (*env)->GetArrayLength(env, body) : 0;
  /* Copied, not pinned: delivering runs callbacks that call back into Java. */
  char *copy = malloc((size_t)n + 1);
  bool ok;
  if (copy) {
    if (n) (*env)->GetByteArrayRegion(env, body, 0, n, (jbyte *)copy);
    ok = sd_ra_deliver((uint32_t)id, status, copy, (size_t)n);
    free(copy);
  } else {
    ok = sd_ra_deliver((uint32_t)id, SD_RA_STATUS_RETRYABLE, NULL, 0);
  }
  return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL FN(attachMemory)(JNIEnv *env, jobject thiz, jboolean attached) {
  (void)env;
  (void)thiz;
  sd_ra_attach_memory(attached == JNI_TRUE);
}

JNIEXPORT void JNICALL FN(doFrame)(JNIEnv *env, jobject thiz) {
  (void)env;
  (void)thiz;
  sd_ra_do_frame();
}

JNIEXPORT void JNICALL FN(idle)(JNIEnv *env, jobject thiz) {
  (void)env;
  (void)thiz;
  sd_ra_idle();
}

JNIEXPORT void JNICALL FN(reset)(JNIEnv *env, jobject thiz) {
  (void)env;
  (void)thiz;
  sd_ra_reset();
}

JNIEXPORT jstring JNICALL FN(richPresence)(JNIEnv *env, jobject thiz) {
  (void)thiz;
  char buf[256];
  sd_ra_rich_presence(buf, sizeof buf);
  return new_string(env, buf);
}

struct list_ctx {
  JNIEnv *env;
  jclass string_class;
  jobjectArray array;
  jsize next;
};

static void list_begin(void *p, size_t count) {
  struct list_ctx *c = p;
  jsize size = (jsize)(count * ENTRY_FIELDS);
  c->array = (*c->env)->NewObjectArray(c->env, size, c->string_class, NULL);
}

static void put(struct list_ctx *c, const char *text) {
  if (!c->array || (*c->env)->ExceptionCheck(c->env)) return;
  jstring s = new_string(c->env, text);
  (*c->env)->SetObjectArrayElement(c->env, c->array, c->next++, s);
  drop(c->env, s);
}

static void list_entry(void *p, const struct sd_ra_entry *e) {
  struct list_ctx *c = p;
  char id[16];
  char points[16];
  char percent[16];
  snprintf(id, sizeof id, "%u", (unsigned)e->id);
  snprintf(points, sizeof points, "%u", (unsigned)e->points);
  snprintf(percent, sizeof percent, "%.1f", (double)e->percent);
  put(c, id);
  put(c, points);
  put(c, e->unlocked ? "1" : "0");
  put(c, e->group);
  put(c, e->title);
  put(c, e->description);
  put(c, e->progress);
  put(c, percent);
  put(c, e->badge_url);
}

JNIEXPORT jobjectArray JNICALL FN(achievements)(JNIEnv *env, jobject thiz) {
  (void)thiz;
  jclass string_class = (*env)->FindClass(env, "java/lang/String");
  if (!string_class) return NULL;
  struct list_ctx c = {env, string_class, NULL, 0};
  struct sd_ra_list_callbacks callbacks = {&c, list_begin, list_entry};
  sd_ra_list(&callbacks);
  if (!c.array && !(*env)->ExceptionCheck(env))
    c.array = (*env)->NewObjectArray(env, 0, string_class, NULL);
  (*env)->DeleteLocalRef(env, string_class);
  return c.array;
}

JNIEXPORT jintArray JNICALL FN(summary)(JNIEnv *env, jobject thiz) {
  (void)thiz;
  struct sd_ra_summary s;
  sd_ra_summary(&s);
  jint values[SUMMARY_FIELDS] = {(jint)s.game_id, (jint)s.achievements, (jint)s.unlocked,
                                 (jint)s.points, (jint)s.points_unlocked};
  jintArray out = (*env)->NewIntArray(env, SUMMARY_FIELDS);
  if (out) (*env)->SetIntArrayRegion(env, out, 0, SUMMARY_FIELDS, values);
  return out;
}

JNIEXPORT jstring JNICALL FN(userAgentClause)(JNIEnv *env, jobject thiz) {
  (void)thiz;
  char buf[64];
  sd_ra_user_agent_clause(buf, sizeof buf);
  return new_string(env, buf);
}
