/* JNI for com.kirbyletsgo.snesduo.engine.NativeScript. Thin: the sandbox lives in pack_script.c.
 * Push helpers adapted from gba-duo v1.0.5 app/src/main/cpp/script.c (GPL-3.0-or-later).
 *
 * The push callbacks run inside the sandbox's protected calls, where a Lua error (out of memory)
 * unwinds with longjmp. So everything the JVM must release is done before or after them: classes
 * and method IDs are looked up up front, strings are copied straight into Lua buffers with
 * GetStringUTFRegion (nothing to release), and array elements are local references (freed when
 * the native method returns at the latest). */
#include <jni.h>
#include <lauxlib.h>
#include <lua.h>
#include <stdlib.h>
#include <string.h>

#include "pack_script.h"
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

/* False (with a Java exception pending) when a lookup failed. */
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

/* Pushes a Java string as a Lua string (modified UTF-8 bytes). */
static void push_java_string(JNIEnv *env, lua_State *L, jstring value) {
  jsize chars = (*env)->GetStringLength(env, value);
  jsize bytes = (*env)->GetStringUTFLength(env, value);
  luaL_Buffer b;
  char *out = luaL_buffinitsize(L, &b, (size_t)bytes + 1u); /* may raise: nothing held yet */
  (*env)->GetStringUTFRegion(env, value, 0, chars, out);
  luaL_pushresultsize(&b, (size_t)bytes);
}

/* Pushes a Java String/Boolean/Long/Integer/Number as a Lua value; null and anything else are
 * nil. */
static void push_java_value(JNIEnv *env, const struct java_types *t, lua_State *L, jobject value) {
  if (!value) {
    lua_pushnil(L);
  } else if ((*env)->IsInstanceOf(env, value, t->string_class)) {
    push_java_string(env, L, (jstring)value);
  } else if ((*env)->IsInstanceOf(env, value, t->boolean_class)) {
    lua_pushboolean(L, (*env)->CallBooleanMethod(env, value, t->boolean_value));
  } else if ((*env)->IsInstanceOf(env, value, t->long_class) ||
             (*env)->IsInstanceOf(env, value, t->integer_class)) {
    lua_pushinteger(L, (lua_Integer)(*env)->CallLongMethod(env, value, t->long_value));
  } else if ((*env)->IsInstanceOf(env, value, t->number_class)) {
    lua_pushnumber(L, (lua_Number)(*env)->CallDoubleMethod(env, value, t->double_value));
  } else {
    lua_pushnil(L);
  }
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
  for (jsize i = 0; i < t->count; i++) {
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

JNIEXPORT jboolean JNICALL FN(load)(JNIEnv *env, jobject thiz, jstring source, jstring pack_dir,
                                    jint cart_map) {
  (void)thiz;
  const char *src = (*env)->GetStringUTFChars(env, source, NULL);
  if (!src) return JNI_FALSE; /* OutOfMemoryError pending: no further JNI calls */
  const char *dir = (*env)->GetStringUTFChars(env, pack_dir, NULL);
  sd_script_set_memory(sd_mem, (int)cart_map);
  bool ok = dir && sd_script_load(src, dir);
  (*env)->ReleaseStringUTFChars(env, source, src);
  if (dir) (*env)->ReleaseStringUTFChars(env, pack_dir, dir);
  return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL FN(tick)(JNIEnv *env, jobject thiz, jlong frame) {
  (void)thiz;
  return take_json(env, sd_script_tick((int64_t)frame));
}

JNIEXPORT jstring JNICALL FN(action)(JNIEnv *env, jobject thiz, jstring name, jobjectArray args,
                                     jstring deny_reason) {
  (void)thiz;
  struct java_types types;
  if (!lookup_types(env, &types)) return NULL;
  const char *name_c = (*env)->GetStringUTFChars(env, name, NULL);
  if (!name_c) {
    release_types(env, &types);
    return NULL;
  }
  const char *deny_c = deny_reason ? (*env)->GetStringUTFChars(env, deny_reason, NULL) : NULL;
  jsize n = args ? (*env)->GetArrayLength(env, args) : 0;
  struct java_table t = {env, &types, NULL, args, n < MAX_ARGS ? n : MAX_ARGS};
  /* A deny reason that couldn't be read still denies. */
  const char *deny = deny_reason ? (deny_c ? deny_c : "writes are not allowed") : NULL;
  char *json = sd_script_action(name_c, push_args, &t, (int)t.count, deny);
  (*env)->ReleaseStringUTFChars(env, name, name_c);
  if (deny_c) (*env)->ReleaseStringUTFChars(env, deny_reason, deny_c);
  release_types(env, &types);
  return take_json(env, json);
}

static jboolean load_table(JNIEnv *env, jobjectArray keys, jobjectArray values,
                           bool (*load)(sd_push_fn, void *)) {
  struct java_types types;
  if (!lookup_types(env, &types)) return JNI_FALSE;
  struct java_table t = {env, &types, keys, values, pairs(env, keys, values)};
  bool ok = load(push_table, &t);
  release_types(env, &types);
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
