/* JNI for com.kirbyletsgo.snesduo.engine.NativeScript. Thin: the sandbox lives in pack_script.c.
 * Push helpers adapted from gba-duo v1.0.5 app/src/main/cpp/script.c (GPL-3.0-or-later).
 *
 * Strings reach the sandbox as standard UTF-8 (sd_utf16_to_utf8), not JNI's modified UTF-8, so a
 * 4-byte character (an emoji) is one 4-byte sequence and round-trips through JSON; main.lua comes
 * in as raw bytes.
 *
 * The push callbacks run inside the sandbox's protected calls, where a Lua error (out of memory)
 * unwinds with longjmp. So everything the JVM must release is done before or after them: classes
 * and method IDs are looked up up front (once per process), strings are copied with GetStringRegion
 * into Lua-owned memory (nothing to release), and array elements are local references (freed when
 * the native method returns at the latest). Once a Java exception is pending no further JNI calls
 * are made (values become nil); it is thrown when the native method returns. */
#include <jni.h>
#include <lauxlib.h>
#include <lua.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>

#include "pack_script.h"
#include "sd_utf.h"
#include "snes_bridge.h"

#define FN(name) Java_com_kirbyletsgo_snesduo_engine_NativeScript_##name
#define MAX_ARGS 16

struct java_types {
  jclass string_class;
  jclass boolean_class;
  jclass long_class;
  jclass integer_class;
  jclass number_class;
  jmethodID boolean_value;
  jmethodID long_value;
  jmethodID double_value;
};

static void release_types(JNIEnv *env, struct java_types *t) {
  jclass classes[] = {t->string_class, t->boolean_class, t->long_class, t->integer_class,
                      t->number_class};
  for (size_t i = 0; i < sizeof(classes) / sizeof(classes[0]); i++) {
    if (classes[i]) (*env)->DeleteLocalRef(env, classes[i]);
  }
}

/* False (with a Java exception pending) when a lookup failed. Local references. */
static bool lookup_types(JNIEnv *env, struct java_types *t) {
  memset(t, 0, sizeof(*t));
  t->string_class = (*env)->FindClass(env, "java/lang/String");
  if (t->string_class) t->boolean_class = (*env)->FindClass(env, "java/lang/Boolean");
  if (t->boolean_class) t->long_class = (*env)->FindClass(env, "java/lang/Long");
  if (t->long_class) t->integer_class = (*env)->FindClass(env, "java/lang/Integer");
  if (t->integer_class) t->number_class = (*env)->FindClass(env, "java/lang/Number");
  if (t->number_class)
    t->boolean_value = (*env)->GetMethodID(env, t->boolean_class, "booleanValue", "()Z");
  if (t->boolean_value)
    t->long_value = (*env)->GetMethodID(env, t->number_class, "longValue", "()J");
  if (t->long_value)
    t->double_value = (*env)->GetMethodID(env, t->number_class, "doubleValue", "()D");
  if (t->double_value) return true;
  release_types(env, t);
  return false;
}

/* java.lang classes are never unloaded, so they are looked up once per process and kept as global
 * references; g_types is written only under g_types_lock and never changes once g_types_ready. */
static pthread_mutex_t g_types_lock = PTHREAD_MUTEX_INITIALIZER;
static struct java_types g_types;
static bool g_types_ready;

static jclass global_class(JNIEnv *env, jclass local) {
  jclass global = (*env)->NewGlobalRef(env, local);
  (*env)->DeleteLocalRef(env, local);
  return global;
}

static void release_global_types(JNIEnv *env, struct java_types *t) {
  jclass classes[] = {t->string_class, t->boolean_class, t->long_class, t->integer_class,
                      t->number_class};
  for (size_t i = 0; i < sizeof(classes) / sizeof(classes[0]); i++) {
    if (classes[i]) (*env)->DeleteGlobalRef(env, classes[i]);
  }
}

/* The cached types; NULL (with a Java exception pending) when a lookup failed. */
static const struct java_types *java_types(JNIEnv *env) {
  pthread_mutex_lock(&g_types_lock);
  if (!g_types_ready) {
    struct java_types t;
    if (lookup_types(env, &t)) {
      t.string_class = global_class(env, t.string_class);
      t.boolean_class = global_class(env, t.boolean_class);
      t.long_class = global_class(env, t.long_class);
      t.integer_class = global_class(env, t.integer_class);
      t.number_class = global_class(env, t.number_class);
      if (t.string_class && t.boolean_class && t.long_class && t.integer_class && t.number_class) {
        g_types = t;
        g_types_ready = true;
      } else {
        release_global_types(env, &t); /* OutOfMemoryError pending */
      }
    }
  }
  const struct java_types *types = g_types_ready ? &g_types : NULL;
  pthread_mutex_unlock(&g_types_lock);
  return types;
}

static bool pending(JNIEnv *env) { return (*env)->ExceptionCheck(env) == JNI_TRUE; }

/* Pushes a Java string as a Lua string (standard UTF-8); nil if a Java exception is pending. */
static void push_java_string(JNIEnv *env, lua_State *L, jstring value) {
  if (pending(env)) {
    lua_pushnil(L);
    return;
  }
  jsize chars = (*env)->GetStringLength(env, value);
  /* Both buffers are Lua memory (may raise; nothing JNI is held). */
  jchar *units = lua_newuserdatauv(L, (size_t)chars * sizeof(jchar) + 1u, 0);
  (*env)->GetStringRegion(env, value, 0, chars, units);
  if (pending(env)) {
    lua_pop(L, 1);
    lua_pushnil(L);
    return;
  }
  luaL_Buffer b;
  char *out = luaL_buffinitsize(L, &b, SD_UTF8_MAX_BYTES(chars) + 1u);
  size_t n = sd_utf16_to_utf8((const uint16_t *)units, (size_t)chars, out);
  luaL_pushresultsize(&b, n);
  lua_remove(L, -2); /* the UTF-16 copy */
}

/* A malloc'd, NUL-terminated standard UTF-8 copy of [value], or NULL (out of memory or a Java
 * exception pending). */
static char *utf8_dup(JNIEnv *env, jstring value) {
  if (!value || pending(env)) return NULL;
  jsize chars = (*env)->GetStringLength(env, value);
  jchar *units = malloc((size_t)chars * sizeof(jchar) + 1u);
  char *out = malloc(SD_UTF8_MAX_BYTES(chars) + 1u);
  if (units && out) {
    (*env)->GetStringRegion(env, value, 0, chars, units);
    if (!pending(env)) {
      out[sd_utf16_to_utf8((const uint16_t *)units, (size_t)chars, out)] = '\0';
      free(units);
      return out;
    }
  }
  free(units);
  free(out);
  return NULL;
}

/* Pushes a Java String/Boolean/Long/Integer/Number as a Lua value; null and anything else are
 * nil. */
static void push_java_value(JNIEnv *env, const struct java_types *t, lua_State *L, jobject value) {
  if (value && !pending(env)) {
    if ((*env)->IsInstanceOf(env, value, t->string_class)) {
      push_java_string(env, L, (jstring)value);
      return;
    }
    if ((*env)->IsInstanceOf(env, value, t->boolean_class)) {
      lua_pushboolean(L, (*env)->CallBooleanMethod(env, value, t->boolean_value));
      return;
    }
    if ((*env)->IsInstanceOf(env, value, t->long_class) ||
        (*env)->IsInstanceOf(env, value, t->integer_class)) {
      lua_pushinteger(L, (lua_Integer)(*env)->CallLongMethod(env, value, t->long_value));
      return;
    }
    if ((*env)->IsInstanceOf(env, value, t->number_class)) {
      lua_pushnumber(L, (lua_Number)(*env)->CallDoubleMethod(env, value, t->double_value));
      return;
    }
  }
  lua_pushnil(L);
}

struct java_table {
  JNIEnv *env;
  const struct java_types *types;
  jobjectArray keys;
  jobjectArray values;
  jsize count;
};

/* { [keys[i]] = values[i], ... } */
static void push_table(lua_State *L, void *ud) {
  struct java_table *t = ud;
  JNIEnv *env = t->env;
  lua_createtable(L, 0, t->count);
  for (jsize i = 0; i < t->count && !pending(env); i++) {
    jstring key = (jstring)(*env)->GetObjectArrayElement(env, t->keys, i);
    if (!key) continue;
    push_java_string(env, L, key);
    (*env)->DeleteLocalRef(env, key);
    jobject value = (*env)->GetObjectArrayElement(env, t->values, i);
    push_java_value(env, t->types, L, value);
    if (value) (*env)->DeleteLocalRef(env, value);
    lua_rawset(L, -3);
  }
}

/* Exactly t->count values, as sd_script_action was told. */
static void push_args(lua_State *L, void *ud) {
  struct java_table *t = ud;
  for (jsize i = 0; i < t->count; i++) {
    if (pending(t->env)) { /* still push exactly count values */
      lua_pushnil(L);
      continue;
    }
    jobject arg = (*t->env)->GetObjectArrayElement(t->env, t->values, i);
    push_java_value(t->env, t->types, L, arg);
    if (arg) (*t->env)->DeleteLocalRef(t->env, arg);
  }
}

static jstring take_json(JNIEnv *env, char *json) {
  if (!json) return NULL;
  /* pack_script's JSON is ASCII plus valid 1-3 byte UTF-8: always valid for NewStringUTF. */
  jstring result = (*env)->NewStringUTF(env, json);
  free(json);
  return result;
}

static jsize pairs(JNIEnv *env, jobjectArray keys, jobjectArray values) {
  if (!keys || !values) return 0;
  jsize k = (*env)->GetArrayLength(env, keys);
  jsize v = (*env)->GetArrayLength(env, values);
  return k < v ? k : v;
}

JNIEXPORT jboolean JNICALL FN(load)(JNIEnv *env, jobject thiz, jbyteArray source, jstring pack_dir,
                                    jint cart_map) {
  (void)thiz;
  if (!source) return JNI_FALSE;
  jsize size = (*env)->GetArrayLength(env, source);
  char *src = malloc((size_t)size + 1u);
  char *dir = utf8_dup(env, pack_dir);
  bool ok = false;
  if (src && dir) {
    (*env)->GetByteArrayRegion(env, source, 0, size, (jbyte *)src);
    if (!pending(env)) {
      sd_script_set_memory(sd_mem, (int)cart_map);
      ok = sd_script_load_buffer(src, (size_t)size, dir);
    }
  }
  free(src);
  free(dir);
  return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL FN(tick)(JNIEnv *env, jobject thiz, jlong frame) {
  (void)thiz;
  return take_json(env, sd_script_tick((int64_t)frame));
}

JNIEXPORT jstring JNICALL FN(action)(JNIEnv *env, jobject thiz, jstring name, jobjectArray args,
                                     jstring deny_reason) {
  (void)thiz;
  const struct java_types *types = java_types(env);
  if (!types) return NULL;
  char *name_c = utf8_dup(env, name);
  char *deny_c = deny_reason ? utf8_dup(env, deny_reason) : NULL;
  char *json = NULL;
  if (name_c && !pending(env)) {
    jsize n = args ? (*env)->GetArrayLength(env, args) : 0;
    struct java_table t = {env, types, NULL, args, n < MAX_ARGS ? n : MAX_ARGS};
    /* A deny reason that couldn't be read still denies. */
    const char *deny = deny_reason ? (deny_c ? deny_c : "writes are not allowed") : NULL;
    json = sd_script_action(name_c, push_args, &t, (int)t.count, deny);
  }
  free(name_c);
  free(deny_c);
  if (pending(env)) {
    free(json);
    return NULL;
  }
  return take_json(env, json);
}

static jboolean load_table(JNIEnv *env, jobjectArray keys, jobjectArray values,
                           bool (*load)(sd_push_fn, void *)) {
  const struct java_types *types = java_types(env);
  if (!types) return JNI_FALSE;
  struct java_table t = {env, types, keys, values, pairs(env, keys, values)};
  bool ok = load(push_table, &t);
  return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL FN(setUi)(JNIEnv *env, jobject thiz, jobjectArray keys,
                                     jobjectArray values) {
  (void)thiz;
  return load_table(env, keys, values, sd_script_set_ui);
}

JNIEXPORT jboolean JNICALL FN(loadStore)(JNIEnv *env, jobject thiz, jobjectArray keys,
                                         jobjectArray values) {
  (void)thiz;
  return load_table(env, keys, values, sd_script_store_load);
}

JNIEXPORT jstring JNICALL FN(takeStore)(JNIEnv *env, jobject thiz) {
  (void)thiz;
  return take_json(env, sd_script_store_take());
}

/* sd_script_last_error keeps only valid 1-3 byte UTF-8, so NewStringUTF accepts it. */
JNIEXPORT jstring JNICALL FN(lastError)(JNIEnv *env, jobject thiz) {
  (void)thiz;
  return (*env)->NewStringUTF(env, sd_script_last_error());
}

JNIEXPORT void JNICALL FN(unload)(JNIEnv *env, jobject thiz) {
  (void)env;
  (void)thiz;
  sd_script_unload();
}
