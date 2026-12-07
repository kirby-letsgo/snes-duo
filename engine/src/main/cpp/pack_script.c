/* The companion pack's Lua sandbox. Adapted from gba-duo v1.0.5 app/src/main/cpp/script.c
 * (https://github.com/khumam/gba-duo), GPL-3.0-or-later: the capped allocator, instruction/time
 * budget, pattern hook, Lua->JSON, pack.require and the action write window come from there. The
 * SNES memory API, store and emu table are new, as is the hardening against budget dodges (see
 * "hardening" below). */
#include "pack_script.h"

#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include <lauxlib.h>
#include <lua.h>
#include <lualib.h>

#include "pack_internal.h"
#include "snes_bridge.h"

#if defined(__linux__) && !defined(__ANDROID__)
#include <sys/random.h>
#include <sys/types.h>
#endif

#ifdef __ANDROID__
#include <android/log.h>
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "SnesDuoPack", __VA_ARGS__)
#else
#define LOGI(...)                                                                                  \
  (fprintf(stderr, "SnesDuoPack: "), fprintf(stderr, __VA_ARGS__), fputc('\n', stderr))
#endif

#define MEMORY_LIMIT ((size_t)16 << 20)
#define BUDGET_TICK 1000000L
#define TIME_TICK_MS 25L
#define BUDGET_LOAD 5000000L
#define TIME_LOAD_MS 250L
#define HOOK_INTERVAL 200
#define JSON_MAX_DEPTH 32
#define JSON_MAX_BYTES ((size_t)1 << 20)
/* Far below BUDGET_TICK (and ~1 ms of work), so the cap, not the budget or the clock, stops big
 * walks; a companion snapshot has a few thousand values at most. */
#define JSON_MAX_STEPS 100000u
#define ACTION_MAX_ARGS 16
#define MODULE_MAX_BYTES ((size_t)1 << 20)
#define MODULE_MAX_NAME 64u
#define LOG_MAX_CHARS 1024
#define LOG_MAX_PER_SECOND 50u
/* Library results are charged one instruction per this many bytes (copying is cheaper than a VM
 * instruction). */
#define RESULT_BYTES_PER_UNIT 16u
/* plain string.find checks the clock after about this many bytes compared. */
#define FIND_CHECK_BYTES (1u << 20)
/* Longest pattern for find/match/gmatch/gsub: bracket classes are scanned per subject byte. */
#define PATTERN_MAX_BYTES 4096u
#define PACK_CACHE_KEY "sd.pack.cache"
#define STORE_KEY "sd.store"

struct script {
  lua_State *L;
  size_t mem_used;
  long left;
  struct timespec deadline;
  char pack_dir[1024];
  char last_error[512];
  bool write_window;
  const char *deny_reason;
  uint32_t action_bytes_left;
  sd_mem_fn mem;
  int cart_map;
  int64_t frame;
  bool store_dirty;
  /* Set when the running call ran out of budget; until the next start_budget nothing may catch
   * that. */
  const char *abort_msg;
};

static struct script S;

/* ---- object names ------------------------------------------------------------------------------
 */

/* tostring/%s of a table, function or userdata shows "table: 1a2b3c4d": a keyed hash of its
 * address (lauxlib.c patch, LUAL_OBJECT_NAME), stable within a load, without leaking the heap
 * layout. The key is re-drawn on every load. */
static uint64_t object_secret;

static uint64_t mix64(uint64_t x) {
  x ^= x >> 30;
  x *= 0xBF58476D1CE4E5B9u;
  x ^= x >> 27;
  x *= 0x94D049BB133111EBu;
  x ^= x >> 31;
  return x;
}

/* 64 random bits from the OS (arc4random_buf on Apple/Android, getrandom on other Linux); the
 * clock and an address mixed with [fallback] if that fails. */
static uint64_t random64(uint64_t fallback) {
  uint64_t r = 0;
#if defined(__APPLE__) || defined(__ANDROID__)
  (void)fallback;
  arc4random_buf(&r, sizeof(r));
  return r;
#else
#if defined(__linux__)
  if (getrandom(&r, sizeof(r), 0) == (ssize_t)sizeof(r)) return r;
#endif
  struct timespec now;
  clock_gettime(CLOCK_MONOTONIC, &now);
  return mix64((uint64_t)now.tv_nsec ^ ((uint64_t)now.tv_sec << 32) ^ (uint64_t)(uintptr_t)&now ^
               fallback);
#endif
}

static void object_secret_init(void) { object_secret = random64(object_secret); }

/* The next of a stream of values derived from object_secret (math.random seeds). */
static uint64_t secret_draw(void) {
  static uint64_t n;
  n++;
  return mix64(object_secret ^ (n * 0x9E3779B97F4A7C15u));
}

/* ltable.c's int/float key hash seed (LUA_HASH_SEED_HOOK, called by lua_newstate). */
lua_Unsigned sd_lua_hash_seed(unsigned int fallback) { return random64(fallback); }

void sd_lua_object_name(lua_State *L, const void *p, char *out, size_t size) {
  (void)L;
  snprintf(out, size, "%08x", (unsigned)(mix64((uint64_t)(uintptr_t)p ^ object_secret) >> 32));
}

/* ---- allocator and budget -------------------------------------------------------------------- */

static bool past_deadline(void) {
  struct timespec now;
  clock_gettime(CLOCK_MONOTONIC, &now);
  return now.tv_sec > S.deadline.tv_sec ||
         (now.tv_sec == S.deadline.tv_sec && now.tv_nsec > S.deadline.tv_nsec);
}

static void abort_call(lua_State *L, const char *why) {
  S.abort_msg = why;
  luaL_error(L, "%s", why);
}

static void check_budget(lua_State *L) {
  if (S.left <= 0) abort_call(L, "script exceeded its instruction budget");
  if (past_deadline()) abort_call(L, "script exceeded its time limit");
}

static void count_hook(lua_State *L, lua_Debug *ar) {
  (void)ar;
  S.left -= HOOK_INTERVAL;
  check_budget(L);
}

/* lstrlib.c calls this on every pattern-match step (LUA_PATTERN_STEP_HOOK); checks the clock every
 * 1024 steps. */
void sd_lua_pattern_step(lua_State *L) {
  static unsigned steps;
  if ((++steps & 1023u) == 0 && past_deadline()) abort_call(L, "script exceeded its time limit");
}

/* lvm.c calls this for every hop through an __index/__newindex table chain (LUA_TAGLOOP_HOOK):
 * one instruction each, the budget checked every 256 hops. */
void sd_lua_tagloop_step(lua_State *L) {
  static unsigned hops;
  S.left--;
  if ((++hops & 255u) == 0) check_budget(L);
}

/* lstring.c/lvm.c charge long-string comparisons here (LUA_QUIET_CHARGE_HOOK). It must not raise
 * (it runs inside table lookups): once the budget is gone it makes the count hook fire on the
 * very next VM instruction, which raises. */
void sd_lua_quiet_charge(size_t units) {
  S.left -= units > (size_t)BUDGET_LOAD ? BUDGET_LOAD : (long)units;
  if (S.left <= 0 && S.L) lua_sethook(S.L, count_hook, LUA_MASKCOUNT, 1);
}

/* ltm.c calls this before every metamethod call (LUA_TMCALL_HOOK): C functions used as
 * metamethods (__lt = rawequal) from C loops never reach the count hook. Same charge. */
void sd_lua_tmcall_step(lua_State *L) {
  static unsigned calls;
  S.left--;
  if ((++calls & 255u) == 0) check_budget(L);
}

void sd_pack_charge(lua_State *L, size_t units) {
  S.left -= units > (size_t)BUDGET_LOAD ? BUDGET_LOAD : (long)units;
  check_budget(L);
}

static void *script_alloc(void *ud, void *ptr, size_t osize, size_t nsize) {
  struct script *s = ud;
  size_t old = ptr ? osize : 0;
  if (nsize == 0) {
    s->mem_used -= old;
    free(ptr);
    return NULL;
  }
  /* Lua raises "not enough memory" (written so a huge nsize can't wrap around). */
  if (nsize > MEMORY_LIMIT || s->mem_used - old > MEMORY_LIMIT - nsize) return NULL;
  void *p = realloc(ptr, nsize);
  if (!p) return NULL;
  s->mem_used = s->mem_used - old + nsize;
  /* A big allocation past the deadline: check on the very next instruction. */
  if (nsize >= 65536 && s->L && past_deadline()) lua_sethook(s->L, count_hook, LUA_MASKCOUNT, 1);
  return p;
}

static void start_budget(long instructions, long ms) {
  if (S.L) lua_sethook(S.L, count_hook, LUA_MASKCOUNT, HOOK_INTERVAL);
  S.left = instructions;
  S.abort_msg = NULL;
  clock_gettime(CLOCK_MONOTONIC, &S.deadline);
  S.deadline.tv_sec += ms / 1000;
  S.deadline.tv_nsec += (ms % 1000) * 1000000L;
  if (S.deadline.tv_nsec >= 1000000000L) {
    S.deadline.tv_sec++;
    S.deadline.tv_nsec -= 1000000000L;
  }
}

static size_t utf8_sequence(const unsigned char *s, size_t n, size_t i, uint32_t *cp);

/* Lua messages can quote pack bytes; last_error keeps only valid 1-3 byte UTF-8 (anything else
 * becomes '?'), so JNI's NewStringUTF accepts it as is. */
static void set_error(const char *message) {
  const unsigned char *in = (const unsigned char *)(message ? message : "unknown error");
  size_t n = strlen((const char *)in);
  size_t out = 0;
  for (size_t i = 0; i < n && out < sizeof(S.last_error) - 1;) {
    uint32_t cp = 0;
    size_t len = utf8_sequence(in, n, i, &cp);
    if (len == 0 || len == 4 || out + len > sizeof(S.last_error) - 1) {
      S.last_error[out++] = '?';
      i++;
    } else {
      memcpy(&S.last_error[out], &in[i], len);
      out += len;
      i += len;
    }
  }
  S.last_error[out] = '\0';
}

/* The error a failed protected call left at the top of [L]; a budget abort wins over whatever a
 * __close handler or message handler raised while unwinding from it. */
static void set_error_from(lua_State *L) {
  const char *message = lua_tostring(L, -1);
  if (S.abort_msg && (!message || !strstr(message, S.abort_msg))) message = S.abort_msg;
  set_error(message);
}

/* A refused write or store.set: false plus why, so the pack can show it. */
static int refused(lua_State *L, const char *why) {
  lua_pushboolean(L, 0);
  lua_pushstring(L, why);
  return 2;
}

/* ---- memory ---------------------------------------------------------------------------------- */

bool sd_pack_read8(uint32_t addr, uint8_t *out) {
  return sd_bus_read8(addr, S.cart_map, S.mem, out);
}

static int unmapped(lua_State *L) {
  lua_pushnil(L);
  lua_pushliteral(L, "unmapped");
  return 2;
}

/* The bus address at stack index [idx], if it is one (0..0xFFFFFF). */
static bool arg_addr(lua_State *L, int idx, uint32_t *addr) {
  lua_Integer a = luaL_checkinteger(L, idx);
  if (a < 0 || a > 0xFFFFFF) return false;
  *addr = (uint32_t)a;
  return true;
}

/* [n] little-endian bytes at the address in argument 1; signed for s8/s16. */
static int read_le(lua_State *L, int n, bool is_signed) {
  uint32_t addr;
  if (!arg_addr(L, 1, &addr)) return unmapped(L);
  uint32_t v = 0;
  for (int i = 0; i < n; i++) {
    uint8_t b;
    uint32_t a = addr + (uint32_t)i;
    if (a > 0xFFFFFFu || !sd_pack_read8(a, &b)) return unmapped(L);
    v |= (uint32_t)b << (8 * i);
  }
  lua_Integer out = (lua_Integer)v;
  uint32_t sign = 1u << (8 * n - 1);
  if (is_signed && (v & sign)) out -= (lua_Integer)sign * 2; /* two's complement, no narrowing */
  lua_pushinteger(L, out);
  return 1;
}

static int l_mem_u8(lua_State *L) { return read_le(L, 1, false); }
static int l_mem_u16(lua_State *L) { return read_le(L, 2, false); }
static int l_mem_u24(lua_State *L) { return read_le(L, 3, false); }
static int l_mem_s8(lua_State *L) { return read_le(L, 1, true); }
static int l_mem_s16(lua_State *L) { return read_le(L, 2, true); }

#define BYTES_MAX 65536

static int l_mem_bytes(lua_State *L) {
  uint32_t addr;
  bool ok = arg_addr(L, 1, &addr);
  lua_Integer n = luaL_checkinteger(L, 2);
  if (n < 0 || n > BYTES_MAX) return luaL_error(L, "mem.bytes: 0 to %d bytes per call", BYTES_MAX);
  if (!ok) return unmapped(L);
  sd_pack_charge(L, (size_t)n);
  luaL_Buffer buf;
  char *out = luaL_buffinitsize(L, &buf, (size_t)n);
  for (lua_Integer i = 0; i < n; i++) {
    uint8_t b;
    uint32_t a = addr + (uint32_t)i;
    if (a > 0xFFFFFFu || !sd_pack_read8(a, &b)) return unmapped(L);
    out[i] = (char)b;
  }
  luaL_pushresultsize(&buf, (size_t)n);
  return 1;
}

static int l_mem_sram(lua_State *L) {
  lua_Integer offset = luaL_checkinteger(L, 1);
  lua_Integer n = luaL_checkinteger(L, 2);
  if (n < 0 || n > BYTES_MAX) return luaL_error(L, "mem.sram: 0 to %d bytes per call", BYTES_MAX);
  size_t size = 0;
  uint8_t *ram = S.mem ? S.mem(SD_MEM_CART_RAM, &size) : NULL;
  if (!ram || offset < 0 || (size_t)offset > size || (size_t)n > size - (size_t)offset) {
    lua_pushnil(L);
    lua_pushliteral(L, "out of range");
    return 2;
  }
  sd_pack_charge(L, (size_t)n);
  lua_pushlstring(L, (const char *)ram + offset, (size_t)n);
  return 1;
}

static int write_checked(lua_State *L, lua_Integer address, const uint8_t *bytes, size_t size) {
  if (!S.write_window)
    return refused(L, S.deny_reason ? S.deny_reason : "writes only work inside an action (a tap)");
  if (size == 0 || size > SD_SCRIPT_WRITE_MAX_PER_CALL)
    return refused(L, "a write must be 1 to 64 bytes");
  if (size > S.action_bytes_left) return refused(L, "at most 256 bytes per action");
  if (address < 0 || address > 0xFFFFFF) return refused(L, "only work RAM (WRAM) can be written");
  /* Every byte must be WRAM before any is written. */
  for (size_t i = 0; i < size; i++) {
    struct sd_bus_ref ref;
    uint32_t a = (uint32_t)address + (uint32_t)i;
    if (a > 0xFFFFFFu || !sd_bus_map(a, SD_CART_NONE, S.mem, &ref) || ref.region != SD_MEM_WRAM)
      return refused(L, "only work RAM (WRAM) can be written");
  }
  for (size_t i = 0; i < size; i++)
    sd_bus_write_wram8((uint32_t)address + (uint32_t)i, S.mem, bytes[i]);
  S.action_bytes_left -= (uint32_t)size;
  LOGI("pack wrote %u byte(s) at $%06X", (unsigned)size, (unsigned)address);
  lua_pushboolean(L, 1);
  return 1;
}

static int l_mem_write8(lua_State *L) {
  lua_Integer address = luaL_checkinteger(L, 1);
  lua_Integer value = luaL_checkinteger(L, 2);
  if (value < -128 || value > 255) return refused(L, "write8 values are -128 to 255");
  uint8_t b[1] = {(uint8_t)(value & 0xFF)};
  return write_checked(L, address, b, sizeof(b));
}

static int l_mem_write16(lua_State *L) {
  lua_Integer address = luaL_checkinteger(L, 1);
  lua_Integer value = luaL_checkinteger(L, 2);
  if (value < -32768 || value > 65535) return refused(L, "write16 values are -32768 to 65535");
  uint8_t b[2] = {(uint8_t)(value & 0xFF), (uint8_t)((value >> 8) & 0xFF)};
  return write_checked(L, address, b, sizeof(b));
}

static int l_mem_write_bytes(lua_State *L) {
  lua_Integer address = luaL_checkinteger(L, 1);
  size_t size = 0;
  const char *bytes = luaL_checklstring(L, 2, &size);
  return write_checked(L, address, (const uint8_t *)bytes, size);
}

/* ---- emu, log -------------------------------------------------------------------------------- */

static int l_emu_frame(lua_State *L) {
  lua_pushinteger(L, (lua_Integer)S.frame);
  return 1;
}

/* log() writes at most LOG_MAX_PER_SECOND lines a second, then one note until the next second. */
static bool log_allowed(void) {
  static struct timespec window;
  static unsigned lines;
  struct timespec now;
  clock_gettime(CLOCK_MONOTONIC, &now);
  if (now.tv_sec != window.tv_sec) {
    window = now;
    lines = 0;
  }
  if (++lines <= LOG_MAX_PER_SECOND) return true;
  if (lines == LOG_MAX_PER_SECOND + 1) LOGI("(pack log suppressed for the rest of this second)");
  return false;
}

static int l_log(lua_State *L) {
  size_t len = 0;
  const char *text = luaL_tolstring(L, 1, &len);
  sd_pack_charge(L, 100 + len / RESULT_BYTES_PER_UNIT);
  if (log_allowed()) LOGI("%.*s", LOG_MAX_CHARS, text);
  lua_pop(L, 1);
  return 0;
}

/* ---- pack.require ---------------------------------------------------------------------------- */

static bool valid_module_name(const char *name, size_t len) {
  if (len == 0 || len > MODULE_MAX_NAME || strlen(name) != len || strstr(name, "..")) return false;
  for (const char *c = name; *c; c++) {
    bool ok = (*c >= 'a' && *c <= 'z') || (*c >= 'A' && *c <= 'Z') || (*c >= '0' && *c <= '9') ||
              *c == '_' || *c == '-' || *c == '.';
    if (!ok) return false;
  }
  return true;
}

static int l_pack_require(lua_State *L) {
  size_t name_len = 0;
  const char *name = luaL_checklstring(L, 1, &name_len);
  if (!valid_module_name(name, name_len))
    return luaL_error(L, "pack.require: invalid module name '%s'",
                      name_len <= MODULE_MAX_NAME ? name : "(too long)");
  lua_getfield(L, LUA_REGISTRYINDEX, PACK_CACHE_KEY);
  if (lua_getfield(L, -1, name) != LUA_TNIL) return 1;
  lua_pop(L, 1);
  char path[1200];
  int path_len = snprintf(path, sizeof(path), "%s/%s.lua", S.pack_dir, name);
  if (path_len < 0 || (size_t)path_len >= sizeof(path))
    return luaL_error(L, "pack.require: path too long for '%s'", name);
  FILE *f = fopen(path, "rb");
  if (!f) return luaL_error(L, "pack.require: no such module '%s'", name);
  char *source = malloc(MODULE_MAX_BYTES);
  size_t n = source ? fread(source, 1, MODULE_MAX_BYTES, f) : 0;
  bool too_big = source && n == MODULE_MAX_BYTES && fgetc(f) != EOF;
  fclose(f);
  if (!source) return luaL_error(L, "pack.require: out of memory");
  if (too_big) {
    free(source);
    return luaL_error(L, "pack.require: module '%s' is over 1 MiB", name);
  }
  int status = luaL_loadbufferx(L, source, n, name, "t");
  free(source);
  sd_pack_charge(L, n / RESULT_BYTES_PER_UNIT);
  if (status != LUA_OK) return lua_error(L);
  lua_call(L, 0, 1);
  lua_pushvalue(L, -1);
  lua_setfield(L, -3, name);
  return 1;
}

/* ---- Lua -> JSON ----------------------------------------------------------------------------- */

/* Output is capped at JSON_MAX_BYTES and the walk at JSON_MAX_STEPS visited values/entries: shared
 * or cyclic tables (t[i] = t) would otherwise expand exponentially up to the depth limit, in C,
 * beyond the budgets. The walk is also charged to the running call's budget, one instruction per
 * visited value/entry, with the clock checked every JSON_CHECK_STEPS. */
#define JSON_CHECK_STEPS 4096u

struct json_buf {
  char *data;
  size_t len;
  size_t cap;
  size_t steps;
  bool failed;
  const char *over_budget; /* why the walk stopped, when it ran out of budget */
};

/* Counts one unit of walking work; false (and failed) once over the cap or the budget. */
static bool json_step(struct json_buf *b) {
  if (b->failed) return false;
  if (++b->steps > JSON_MAX_STEPS) b->failed = true;
  if ((b->steps % JSON_CHECK_STEPS) == 0) {
    S.left -= (long)JSON_CHECK_STEPS;
    if (S.left <= 0)
      b->over_budget = "script exceeded its instruction budget";
    else if (past_deadline())
      b->over_budget = "script exceeded its time limit";
    if (b->over_budget) b->failed = true;
  }
  return !b->failed;
}

static bool json_reserve(struct json_buf *b, size_t extra) {
  if (b->failed) return false;
  if (extra > JSON_MAX_BYTES || b->len + extra > JSON_MAX_BYTES) {
    b->failed = true;
    return false;
  }
  if (b->len + extra + 1 <= b->cap) return true;
  size_t cap = b->cap ? b->cap : 256;
  while (b->len + extra + 1 > cap) cap *= 2;
  char *data = realloc(b->data, cap);
  if (!data) {
    b->failed = true;
    return false;
  }
  b->data = data;
  b->cap = cap;
  return true;
}

static void json_append(struct json_buf *b, const char *s, size_t n) {
  if (!json_reserve(b, n)) return;
  memcpy(b->data + b->len, s, n);
  b->len += n;
  b->data[b->len] = '\0';
}

static void json_append_str(struct json_buf *b, const char *s) { json_append(b, s, strlen(s)); }

/* Length (1-4) of the valid UTF-8 sequence at s[i], or 0; the code point goes to *cp. */
static size_t utf8_sequence(const unsigned char *s, size_t n, size_t i, uint32_t *cp) {
  unsigned char c = s[i];
  size_t len;
  uint32_t v;
  if (c < 0x80) {
    *cp = c;
    return 1;
  } else if ((c & 0xE0) == 0xC0) {
    len = 2;
    v = c & 0x1Fu;
  } else if ((c & 0xF0) == 0xE0) {
    len = 3;
    v = c & 0x0Fu;
  } else if ((c & 0xF8) == 0xF0) {
    len = 4;
    v = c & 0x07u;
  } else {
    return 0;
  }
  if (i + len > n) return 0;
  for (size_t k = 1; k < len; k++) {
    if ((s[i + k] & 0xC0) != 0x80) return 0;
    v = (v << 6) | (s[i + k] & 0x3Fu);
  }
  static const uint32_t minimum[5] = {0, 0, 0x80, 0x800, 0x10000};
  if (v < minimum[len] || v > 0x10FFFF || (v >= 0xD800 && v <= 0xDFFF)) return 0;
  *cp = v;
  return len;
}

/* A JSON string safe for JNI's NewStringUTF: invalid bytes become U+FFFD, 4-byte sequences
 * surrogate escapes. */
static void json_append_escaped(struct json_buf *b, const char *str, size_t n) {
  const unsigned char *s = (const unsigned char *)str;
  json_append(b, "\"", 1);
  for (size_t i = 0; i < n;) {
    unsigned char c = s[i];
    char esc[16];
    if (c == '"' || c == '\\') {
      esc[0] = '\\';
      esc[1] = (char)c;
      json_append(b, esc, 2);
      i++;
    } else if (c == '\n') {
      json_append_str(b, "\\n");
      i++;
    } else if (c < 0x20) {
      snprintf(esc, sizeof(esc), "\\u%04x", c);
      json_append_str(b, esc);
      i++;
    } else if (c < 0x80) {
      json_append(b, (const char *)&s[i], 1);
      i++;
    } else {
      uint32_t cp = 0;
      size_t len = utf8_sequence(s, n, i, &cp);
      if (len == 0) {
        json_append_str(b, "\\ufffd");
        i++;
      } else if (len == 4) {
        uint32_t v = cp - 0x10000u;
        snprintf(esc, sizeof(esc), "\\u%04x\\u%04x", (unsigned)(0xD800u + (v >> 10)),
                 (unsigned)(0xDC00u + (v & 0x3FFu)));
        json_append_str(b, esc);
        i += 4;
      } else {
        json_append(b, (const char *)&s[i], len);
        i += len;
      }
    }
  }
  json_append(b, "\"", 1);
}

static bool table_is_array(lua_State *L, int idx, struct json_buf *b) {
  lua_Integer n = (lua_Integer)lua_rawlen(L, idx);
  if (n == 0) return false;
  lua_Integer count = 0;
  lua_pushnil(L);
  while (lua_next(L, idx) != 0) {
    lua_pop(L, 1);
    if (!json_step(b)) {
      lua_pop(L, 1);
      return false;
    }
    count++;
  }
  return count == n;
}

/* Raw access only (no metamethods). Runs inside a protected call (json_body). */
static void json_serialize(lua_State *L, int idx, struct json_buf *b, int depth) {
  idx = lua_absindex(L, idx);
  if (!json_step(b)) return;
  if (depth > JSON_MAX_DEPTH || !lua_checkstack(L, 4)) {
    json_append_str(b, "null");
    return;
  }
  switch (lua_type(L, idx)) {
  case LUA_TBOOLEAN:
    json_append_str(b, lua_toboolean(L, idx) ? "true" : "false");
    break;
  case LUA_TNUMBER: {
    char num[64];
    if (lua_isinteger(L, idx)) {
      snprintf(num, sizeof(num), "%lld", (long long)lua_tointeger(L, idx));
    } else {
      double d = lua_tonumber(L, idx);
      if (isnan(d) || isinf(d)) {
        snprintf(num, sizeof(num), "null");
      } else {
        snprintf(num, sizeof(num), "%.17g", d);
      }
    }
    json_append_str(b, num);
    break;
  }
  case LUA_TSTRING: {
    size_t len;
    const char *s = lua_tolstring(L, idx, &len);
    json_append_escaped(b, s, len);
    break;
  }
  case LUA_TTABLE:
    if (table_is_array(L, idx, b)) {
      json_append(b, "[", 1);
      lua_Integer n = (lua_Integer)lua_rawlen(L, idx);
      for (lua_Integer i = 1; i <= n && !b->failed; i++) {
        if (i > 1) json_append(b, ",", 1);
        lua_rawgeti(L, idx, i);
        json_serialize(L, -1, b, depth + 1);
        lua_pop(L, 1);
      }
      json_append(b, "]", 1);
    } else {
      json_append(b, "{", 1);
      bool first = true;
      lua_pushnil(L);
      while (lua_next(L, idx) != 0) {
        if (!json_step(b)) {
          lua_pop(L, 2);
          break;
        }
        if (lua_type(L, -2) == LUA_TSTRING) {
          if (!first) json_append(b, ",", 1);
          first = false;
          size_t klen;
          const char *key = lua_tolstring(L, -2, &klen);
          json_append_escaped(b, key, klen);
          json_append(b, ":", 1);
          json_serialize(L, -1, b, depth + 1);
        }
        lua_pop(L, 1);
      }
      json_append(b, "}", 1);
    }
    break;
  default:
    json_append_str(b, "null");
    break;
  }
}

static int json_body(lua_State *L) {
  struct json_buf *b = lua_touserdata(L, 1);
  json_serialize(L, 2, b, 0);
  return 0;
}

/* Serialises the value at the top of the stack (and pops it). malloc'd JSON, or NULL with the error
 * set. */
static char *pop_json(lua_State *L, const char *what) {
  struct json_buf b = {0};
  lua_pushcfunction(L, json_body);
  lua_pushlightuserdata(L, &b);
  lua_pushvalue(L, -3);
  int status = lua_pcall(L, 2, 0, 0);
  if (status != LUA_OK) lua_pop(L, 1);
  lua_pop(L, 1);
  if (status != LUA_OK || b.failed || !b.data) {
    free(b.data);
    char message[160];
    if (b.over_budget) {
      snprintf(message, sizeof(message), "converting the %s result: %s", what, b.over_budget);
    } else {
      snprintf(message, sizeof(message), "%s result could not be converted (too large?)", what);
    }
    set_error(message);
    return NULL;
  }
  return b.data;
}

/* ---- store ----------------------------------------------------------------------------------- */

static bool store_valid_key(const char *key, size_t len) {
  if (len == 0 || len > SD_STORE_MAX_KEY_LEN) return false;
  for (size_t i = 0; i < len; i++) {
    char c = key[i];
    bool ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') ||
              c == '_' || c == '-' || c == '.';
    if (!ok) return false;
  }
  return true;
}

/* NULL when the value at [idx] may be stored, else why not. */
static const char *store_value_problem(lua_State *L, int idx) {
  switch (lua_type(L, idx)) {
  case LUA_TNIL:
  case LUA_TBOOLEAN:
    return NULL;
  case LUA_TNUMBER:
    return (!lua_isinteger(L, idx) && !isfinite(lua_tonumber(L, idx))) ? "numbers must be finite"
                                                                       : NULL;
  case LUA_TSTRING:
    return lua_rawlen(L, idx) > SD_STORE_MAX_STRING ? "strings are at most 1024 bytes" : NULL;
  default:
    return "store values are strings, numbers, booleans or nil";
  }
}

static int store_count(lua_State *L, int idx) {
  int n = 0;
  lua_pushnil(L);
  while (lua_next(L, idx) != 0) {
    n++;
    lua_pop(L, 1);
  }
  return n;
}

/* Serialised size of the table at [idx], or SIZE_MAX when it can't be serialised. */
static size_t json_size(lua_State *L, int idx) {
  struct json_buf b = {0};
  json_serialize(L, idx, &b, 0);
  size_t len = b.failed ? (size_t)-1 : b.len;
  free(b.data);
  return len;
}

static int l_store_get(lua_State *L) {
  const char *key = luaL_checkstring(L, 1);
  lua_getfield(L, LUA_REGISTRYINDEX, STORE_KEY);
  lua_getfield(L, -1, key);
  return 1;
}

static int l_store_set(lua_State *L) {
  size_t klen;
  const char *key = luaL_checklstring(L, 1, &klen);
  if (!store_valid_key(key, klen))
    return refused(L, "store keys are 1-64 letters, digits, '_', '-' or '.'");
  const char *problem = store_value_problem(L, 2);
  if (problem) return refused(L, problem);
  lua_settop(L, 2);
  lua_getfield(L, LUA_REGISTRYINDEX, STORE_KEY); /* 3 */
  lua_getfield(L, 3, key);                       /* 4: old value */
  if (!lua_isnil(L, 2) && lua_isnil(L, 4) && store_count(L, 3) >= SD_STORE_MAX_KEYS)
    return refused(L, "at most 64 store keys");
  bool same = lua_rawequal(L, 2, 4);
  lua_pushvalue(L, 2);
  lua_setfield(L, 3, key);
  size_t size = json_size(L, 3);
  sd_pack_charge(L, size == (size_t)-1 ? SD_STORE_MAX_BYTES : size);
  if (size > SD_STORE_MAX_BYTES) {
    lua_pushvalue(L, 4);
    lua_setfield(L, 3, key);
    return refused(L, "the store is full (8 KiB)");
  }
  if (!same) S.store_dirty = true;
  lua_pushboolean(L, 1);
  return 1;
}

/* ---- hardening ------------------------------------------------------------------------------- */

/* The count hook only sees VM instructions. gba-duo's sandbox left these ways around the budgets:
 *  - pcall/xpcall caught the budget error, so `while true do pcall(spin) end` never ended;
 *  - an error raised from the count hook runs xpcall's message handler right there, with hooks
 *    still off (ldo.c luaD_hook), so `xpcall(f, spin)` spun forever;
 *  - __gc finalizers run with hooks off (lgc.c GCTM), so a looping finalizer hung the thread;
 *  - C loops nothing charged: string.rep('', huge), table.move/insert/remove over huge ranges or
 *    __len, plain string.find (lmemfind is O(n*m)), and long C calls in a tight loop overshooting
 *    the clock up to 200-fold (the hook checks it every HOOK_INTERVAL instructions);
 *  - pattern matching: lstrlib.c calls sd_lua_pattern_step per step and per inner scanning loop
 *    iteration (local patch), and patterns are capped at PATTERN_MAX_BYTES.
 * So every function of string/table/utf8, plus pcall, xpcall and setmetatable, is wrapped: a
 * pre-charge for the loops above, the call in a protected call (errors re-raised with the
 * function's name filled in), then its results charged and the budget (clock included) checked;
 * a budget abort the callee swallowed is re-raised. setmetatable refuses __gc. */
enum guard_kind {
  GUARD_PLAIN,
  GUARD_XPCALL,
  GUARD_SETMETATABLE,
  GUARD_REP,
  GUARD_MOVE,
  GUARD_SORT,
  GUARD_INSERT,
  GUARD_REMOVE,
  GUARD_FIND,
  GUARD_PATTERN,
  GUARD_GSUB,      /* pattern cap, and the replacement string's bytes pre-charged */
  GUARD_ARGBYTES,  /* work proportional to the string arguments (pack, utf8.len, ...) */
  GUARD_FORMAT,    /* string.format: argument bytes, and no %p (heap addresses) */
  GUARD_RANDOMSEED /* math.randomseed: returns nothing (its seeds can include an address) */
};

static void raise_abort(lua_State *L) {
  lua_pushstring(L, S.abort_msg);
  lua_error(L);
}

static size_t clamp_units(lua_Integer n) {
  if (n <= 0) return 0;
  return n > BUDGET_LOAD ? (size_t)BUDGET_LOAD : (size_t)n;
}

/* luaL_len (honouring __len, like the table library) of argument 1 when it's a table, else 0. */
static lua_Integer table_len(lua_State *L) {
  return lua_type(L, 1) == LUA_TTABLE ? luaL_len(L, 1) : 0;
}

static lua_Integer int_arg(lua_State *L, int idx, lua_Integer fallback) {
  int ok = 0;
  lua_Integer v = lua_tointegerx(L, idx, &ok);
  return ok ? v : fallback;
}

/* Wraps xpcall's message handler: once the budget is gone it returns the error untouched instead of
 * running pack code, which may be running with hooks off. */
static int l_message_handler(lua_State *L) {
  if (S.abort_msg) return 1;
  lua_pushvalue(L, lua_upvalueindex(1));
  lua_insert(L, 1);
  lua_call(L, lua_gettop(L) - 1, 1);
  return 1;
}

/* Pattern argument 2 of find/match/gmatch/gsub: at most PATTERN_MAX_BYTES. */
static void check_pattern(lua_State *L) {
  if (lua_type(L, 2) == LUA_TSTRING && lua_rawlen(L, 2) > PATTERN_MAX_BYTES)
    luaL_error(L, "pattern too long (at most %d bytes)", (int)PATTERN_MAX_BYTES);
}

/* Charges the string arguments' bytes, RESULT_BYTES_PER_UNIT per instruction. */
static void charge_string_args(lua_State *L) {
  size_t bytes = 0;
  for (int i = 1; i <= lua_gettop(L); i++) {
    if (lua_type(L, i) == LUA_TSTRING) bytes += lua_rawlen(L, i);
  }
  sd_pack_charge(L, bytes / RESULT_BYTES_PER_UNIT);
}

/* string.format's %p prints a heap address (an ASLR leak): refused. */
static void check_format(lua_State *L) {
  size_t len = 0;
  const char *f = lua_type(L, 1) == LUA_TSTRING ? lua_tolstring(L, 1, &len) : NULL;
  for (size_t i = 0; f && i < len; i++) {
    if (f[i] != '%') continue;
    i++;
    if (i < len && f[i] == '%') continue;
    while (i < len && strchr("-+ #0123456789.", f[i]) && f[i] != '\0') i++;
    if (i < len && f[i] == 'p') luaL_error(L, "string.format: %%p is not available in packs");
  }
}

static void pre_charge(lua_State *L, int kind) {
  switch (kind) {
  case GUARD_ARGBYTES:
    charge_string_args(L);
    break;
  case GUARD_FORMAT:
    check_format(L);
    charge_string_args(L);
    break;
  case GUARD_PATTERN:
    check_pattern(L);
    break;
  case GUARD_GSUB:
    check_pattern(L);
    if (lua_type(L, 3) == LUA_TSTRING) sd_pack_charge(L, lua_rawlen(L, 3) / RESULT_BYTES_PER_UNIT);
    break;
  case GUARD_RANDOMSEED: /* no arguments: seeds from object_secret's stream, not time and &L */
    if (lua_gettop(L) == 0) {
      lua_pushinteger(L, (lua_Integer)(secret_draw() >> 1));
      lua_pushinteger(L, (lua_Integer)(secret_draw() >> 1));
    }
    break;
  case GUARD_XPCALL:
    if (lua_type(L, 2) == LUA_TFUNCTION) {
      lua_pushvalue(L, 2);
      lua_pushcclosure(L, l_message_handler, 1);
      lua_replace(L, 2);
    }
    break;
  case GUARD_SETMETATABLE:
    if (lua_type(L, 2) == LUA_TTABLE) {
      lua_pushliteral(L, "__gc");
      bool has_gc = lua_rawget(L, 2) != LUA_TNIL;
      lua_pop(L, 1);
      if (has_gc) luaL_error(L, "setmetatable: __gc metamethods are not allowed in packs");
    }
    break;
  case GUARD_REP: {
    /* An empty string and separator loop n times copying nothing; anything else allocates its
     * result. */
    size_t len = 0;
    size_t sep = 0;
    if (lua_type(L, 1) == LUA_TSTRING) lua_tolstring(L, 1, &len);
    if (lua_type(L, 3) == LUA_TSTRING) lua_tolstring(L, 3, &sep);
    if (len == 0 && sep == 0) sd_pack_charge(L, clamp_units(int_arg(L, 2, 0)));
    break;
  }
  case GUARD_MOVE: {
    lua_Integer f = int_arg(L, 2, 0);
    lua_Integer e = int_arg(L, 3, 0);
    lua_Unsigned span = (lua_Unsigned)e - (lua_Unsigned)f; /* e - f without signed overflow */
    if (e >= f)
      sd_pack_charge(L,
                     span >= (lua_Unsigned)BUDGET_LOAD ? (size_t)BUDGET_LOAD : (size_t)span + 1u);
    break;
  }
  case GUARD_SORT: {
    /* Without a Lua comparator (none, or a C function, or C __lt metamethods) no VM instruction
     * runs while sorting: charge the n*ceil(log2 n) comparisons up front. */
    lua_Integer n = table_len(L);
    bool c_compare = lua_isnoneornil(L, 2) || lua_iscfunction(L, 2);
    if (!c_compare || n <= 1) {
      sd_pack_charge(L, clamp_units(n));
    } else if (n >= BUDGET_LOAD) {
      sd_pack_charge(L, (size_t)BUDGET_LOAD);
    } else {
      size_t log2n = 0;
      while (((size_t)1 << log2n) < (size_t)n) log2n++;
      sd_pack_charge(L, clamp_units(n * (lua_Integer)log2n)); /* n < 5M, log2n <= 23: no overflow */
    }
    break;
  }
  case GUARD_INSERT: /* insert(t, pos, v) shifts len - pos + 1 elements */
    if (lua_gettop(L) == 3) {
      lua_Integer n = table_len(L);
      lua_Integer pos = int_arg(L, 2, n);
      if (pos >= 1 && pos <= n) sd_pack_charge(L, clamp_units(n - pos + 1));
    }
    break;
  case GUARD_REMOVE: /* remove(t, pos) shifts len - pos elements */
    if (lua_gettop(L) >= 2) {
      lua_Integer n = table_len(L);
      lua_Integer pos = int_arg(L, 2, n);
      if (pos >= 1 && pos <= n) sd_pack_charge(L, clamp_units(n - pos));
    }
    break;
  default:
    break;
  }
}

static bool has_pattern_specials(const char *p, size_t len) {
  static const char specials[] = "^$*+?.([%-";
  for (size_t i = 0; i < len; i++) {
    if (p[i] != '\0' && memchr(specials, p[i], sizeof(specials) - 1)) return true;
  }
  return false;
}

/* string.find when lstrlib would use lmemfind (plain, or no pattern specials): the same search and
 * results, with the clock checked as the compared bytes add up. -1 when the original should handle
 * the call (patterns, and argument errors so their messages stay Lua's). */
static int plain_find(lua_State *L) {
  int t1 = lua_type(L, 1);
  int t2 = lua_type(L, 2);
  if ((t1 != LUA_TSTRING && t1 != LUA_TNUMBER) || (t2 != LUA_TSTRING && t2 != LUA_TNUMBER))
    return -1;
  lua_Integer pos = 1;
  if (!lua_isnoneornil(L, 3)) {
    int ok = 0;
    pos = lua_tointegerx(L, 3, &ok);
    if (!ok) return -1;
  }
  size_t ls = 0;
  size_t lp = 0;
  const char *s = lua_tolstring(L, 1, &ls);
  const char *p = lua_tolstring(L, 2, &lp);
  if (!lua_toboolean(L, 4) && has_pattern_specials(p, lp)) return -1;
  /* posrelatI from lstrlib.c */
  size_t init;
  if (pos > 0) {
    init = (size_t)pos - 1u;
  } else if (pos == 0 || pos < -(lua_Integer)ls) {
    init = 0;
  } else {
    init = (size_t)((lua_Integer)ls + pos);
  }
  if (init > ls) {
    lua_pushnil(L);
    return 1;
  }
  const char *found = NULL;
  if (lp == 0) {
    found = s + init;
  } else if (lp <= ls - init) {
    const char *at = s + init;
    size_t left = ls - init - (lp - 1u); /* candidate start positions */
    size_t work = 0;
    const char *hit;
    while (left > 0 && (hit = memchr(at, p[0], left)) != NULL) {
      if (memcmp(hit + 1, p + 1, lp - 1u) == 0) {
        found = hit;
        break;
      }
      work += (size_t)(hit - at) + lp;
      if (work >= FIND_CHECK_BYTES) {
        work = 0;
        if (past_deadline()) abort_call(L, "script exceeded its time limit");
      }
      left -= (size_t)(hit - at) + 1u;
      at = hit + 1;
    }
  }
  if (!found) {
    lua_pushnil(L);
    return 1;
  }
  lua_pushinteger(L, (lua_Integer)(found - s) + 1);
  lua_pushinteger(L, (lua_Integer)(found - s) + (lua_Integer)lp);
  return 2;
}

/* Upvalues: 1 the original function, 2 its name ("string.rep"), 3 its guard_kind. */
static int l_guarded(lua_State *L) {
  int kind = (int)lua_tointeger(L, lua_upvalueindex(3));
  pre_charge(L, kind);
  int nres = kind == GUARD_FIND ? plain_find(L) : -1;
  if (kind == GUARD_FIND && nres < 0) check_pattern(L); /* a pattern search, not a plain one */
  int base = 0;
  if (nres < 0) {
    int nargs = lua_gettop(L);
    lua_pushvalue(L, lua_upvalueindex(1));
    lua_insert(L, 1);
    if (lua_pcall(L, nargs, LUA_MULTRET, 0) != LUA_OK) {
      if (S.abort_msg) raise_abort(L);
      /* A C function called from C can't find its own name: "bad argument #1 to '?'". */
      const char *msg = lua_tostring(L, -1);
      if (msg && strncmp(msg, "bad argument #", 14) == 0 && strstr(msg, "to '?'")) {
        lua_pushfstring(L, "to '%s'", lua_tostring(L, lua_upvalueindex(2)));
        luaL_gsub(L, msg, "to '?'", lua_tostring(L, -1));
      }
      return lua_error(L);
    }
    nres = lua_gettop(L);
    if (kind == GUARD_RANDOMSEED) {
      lua_settop(L, 0);
      nres = 0;
    }
  } else {
    base = lua_gettop(L) - nres;
  }
  if (S.abort_msg) raise_abort(L); /* pcall/xpcall swallowed it */
  size_t bytes = 0;
  for (int i = base + 1; i <= base + nres; i++) {
    if (lua_type(L, i) == LUA_TSTRING) bytes += lua_rawlen(L, i);
  }
  sd_pack_charge(L, (size_t)nres + bytes / RESULT_BYTES_PER_UNIT);
  return nres;
}

struct guard_override {
  const char *name;
  int kind;
};

/* Wraps every function in the table at the top of the stack ([lib] names it in errors). */
static void guard_table(lua_State *L, const char *lib, const struct guard_override *overrides) {
  int t = lua_gettop(L);
  lua_pushnil(L);
  while (lua_next(L, t) != 0) {
    if (lua_type(L, -2) == LUA_TSTRING && lua_type(L, -1) == LUA_TFUNCTION) {
      const char *name = lua_tostring(L, -2);
      int kind = GUARD_PLAIN;
      for (const struct guard_override *o = overrides; o && o->name; o++) {
        if (strcmp(o->name, name) == 0) kind = o->kind;
      }
      lua_pushvalue(L, -2);                   /* key */
      lua_pushvalue(L, -2);                   /* 1: original */
      lua_pushfstring(L, "%s.%s", lib, name); /* 2: name */
      lua_pushinteger(L, kind);               /* 3: kind */
      lua_pushcclosure(L, l_guarded, 3);
      lua_rawset(L, t); /* replacing an existing key's value during lua_next is allowed */
    }
    lua_pop(L, 1);
  }
}

static void guard_globals(lua_State *L) {
  static const char *const base[] = {"pcall", "xpcall", "setmetatable"};
  lua_pushglobaltable(L);
  int g = lua_gettop(L);
  for (size_t i = 0; i < sizeof(base) / sizeof(base[0]); i++) {
    lua_getfield(L, g, base[i]);
    lua_pushstring(L, base[i]);
    int kind = GUARD_PLAIN;
    if (strcmp(base[i], "setmetatable") == 0) kind = GUARD_SETMETATABLE;
    if (strcmp(base[i], "xpcall") == 0) kind = GUARD_XPCALL;
    lua_pushinteger(L, kind);
    lua_pushcclosure(L, l_guarded, 3);
    lua_setfield(L, g, base[i]);
  }
  lua_getfield(L, g, "math");
  lua_getfield(L, -1, "randomseed");
  lua_pushliteral(L, "math.randomseed");
  lua_pushinteger(L, GUARD_RANDOMSEED);
  lua_pushcclosure(L, l_guarded, 3);
  lua_setfield(L, -2, "randomseed");
  lua_pop(L, 1);
  static const struct guard_override string_kinds[] = {{"rep", GUARD_REP},
                                                       {"find", GUARD_FIND},
                                                       {"match", GUARD_PATTERN},
                                                       {"gmatch", GUARD_PATTERN},
                                                       {"gsub", GUARD_GSUB},
                                                       {"format", GUARD_FORMAT},
                                                       {"pack", GUARD_ARGBYTES},
                                                       {"packsize", GUARD_ARGBYTES},
                                                       {"unpack", GUARD_ARGBYTES},
                                                       {"upper", GUARD_ARGBYTES},
                                                       {"lower", GUARD_ARGBYTES},
                                                       {"reverse", GUARD_ARGBYTES},
                                                       {NULL, 0}};
  static const struct guard_override utf8_kinds[] = {{"len", GUARD_ARGBYTES},
                                                     {"offset", GUARD_ARGBYTES},
                                                     {"codepoint", GUARD_ARGBYTES},
                                                     {NULL, 0}};
  static const struct guard_override table_kinds[] = {{"move", GUARD_MOVE},
                                                      {"sort", GUARD_SORT},
                                                      {"insert", GUARD_INSERT},
                                                      {"remove", GUARD_REMOVE},
                                                      {NULL, 0}};
  static const char *const libs[] = {"string", "table", "utf8"};
  for (size_t i = 0; i < sizeof(libs) / sizeof(libs[0]); i++) {
    lua_getfield(L, g, libs[i]);
    guard_table(L, libs[i], i == 0 ? string_kinds : i == 1 ? table_kinds : utf8_kinds);
    lua_pop(L, 1);
  }
  lua_pop(L, 1);
}

/* ---- setup ----------------------------------------------------------------------------------- */

static void remove_global(lua_State *L, const char *name) {
  lua_pushnil(L);
  lua_setglobal(L, name);
}

static void register_api(lua_State *L) {
  static const luaL_Reg mem_funcs[] = {{"u8", l_mem_u8},
                                       {"u16", l_mem_u16},
                                       {"u24", l_mem_u24},
                                       {"s8", l_mem_s8},
                                       {"s16", l_mem_s16},
                                       {"bytes", l_mem_bytes},
                                       {"sram", l_mem_sram},
                                       {"write8", l_mem_write8},
                                       {"write16", l_mem_write16},
                                       {"writeBytes", l_mem_write_bytes},
                                       {NULL, NULL}};
  luaL_newlib(L, mem_funcs);
  lua_setglobal(L, "mem");

  static const luaL_Reg pack_funcs[] = {{"require", l_pack_require}, {NULL, NULL}};
  luaL_newlib(L, pack_funcs);
  lua_setglobal(L, "pack");

  static const luaL_Reg emu_funcs[] = {{"frame", l_emu_frame}, {NULL, NULL}};
  luaL_newlib(L, emu_funcs);
  lua_setglobal(L, "emu");

  static const luaL_Reg store_funcs[] = {{"get", l_store_get}, {"set", l_store_set}, {NULL, NULL}};
  luaL_newlib(L, store_funcs);
  lua_setglobal(L, "store");

  lua_pushcfunction(L, l_log);
  lua_setglobal(L, "log");

  sd_pack_register_helpers(L);
}

static int setup_body(lua_State *L) {
  luaL_requiref(L, LUA_GNAME, luaopen_base, 1);
  luaL_requiref(L, LUA_TABLIBNAME, luaopen_table, 1);
  luaL_requiref(L, LUA_STRLIBNAME, luaopen_string, 1);
  luaL_requiref(L, LUA_MATHLIBNAME, luaopen_math, 1);
  luaL_requiref(L, LUA_UTF8LIBNAME, luaopen_utf8, 1);
  lua_settop(L, 0);
  remove_global(L, "dofile");
  remove_global(L, "loadfile");
  remove_global(L, "load");
  remove_global(L, "collectgarbage");
  remove_global(L, "require");
  remove_global(L, "print");
  remove_global(L, "warn");
  lua_getglobal(L, "string");
  lua_pushnil(L);
  lua_setfield(L, -2, "dump");
  lua_pop(L, 1);
  guard_globals(L);
  /* lmathlib seeded math.random from time and the lua_State address (recoverable from outputs):
   * reseed from object_secret through the guarded randomseed. */
  lua_getglobal(L, "math");
  lua_getfield(L, -1, "randomseed");
  lua_call(L, 0, 0);
  lua_pop(L, 1);
  lua_newtable(L);
  lua_setfield(L, LUA_REGISTRYINDEX, PACK_CACHE_KEY);
  lua_newtable(L);
  lua_setfield(L, LUA_REGISTRYINDEX, STORE_KEY);
  register_api(L);
  return 0;
}

/* ---- public API ------------------------------------------------------------------------------ */

void sd_script_set_memory(sd_mem_fn mem, int cart_map) {
  S.mem = mem;
  S.cart_map = cart_map;
}

const char *sd_script_last_error(void) { return S.last_error; }

bool sd_script_loaded(void) { return S.L != NULL; }

void sd_script_unload(void) {
  if (S.L) lua_close(S.L);
  S.L = NULL;
  S.mem_used = 0;
  S.write_window = false;
  S.deny_reason = NULL;
  S.action_bytes_left = 0;
  S.store_dirty = false;
  S.abort_msg = NULL;
}

/* Pushes the global [name] with raw access. The engine's own lookups run inside protected calls and
 * skip _G's metamethods: a strict-mode pack (__index raising on unknown globals) must not break
 * them, and an error or out-of-memory outside a protected call would be a Lua panic (abort) on the
 * emulation thread. */
static int raw_global(lua_State *L, const char *name) {
  lua_pushglobaltable(L);
  lua_pushstring(L, name);
  int type = lua_rawget(L, -2);
  lua_remove(L, -2);
  return type;
}

static int init_body(lua_State *L) {
  if (raw_global(L, "init") != LUA_TFUNCTION) return 0;
  start_budget(BUDGET_LOAD, TIME_LOAD_MS);
  lua_call(L, 0, 0);
  return 0;
}

static bool fail_load(lua_State *L) {
  set_error_from(L);
  sd_script_unload();
  return false;
}

bool sd_script_load(const char *source, const char *pack_dir) {
  return sd_script_load_buffer(source, strlen(source), pack_dir);
}

bool sd_script_load_buffer(const char *source, size_t size, const char *pack_dir) {
  sd_script_unload();
  S.last_error[0] = '\0';
  S.frame = 0;
  if (!pack_dir) pack_dir = ".";
  if (strlen(pack_dir) >= sizeof(S.pack_dir)) {
    set_error("the pack folder path is too long");
    return false;
  }
  snprintf(S.pack_dir, sizeof(S.pack_dir), "%s", pack_dir);
  object_secret_init();
  lua_State *L = lua_newstate(script_alloc, &S);
  if (!L) {
    set_error("could not create the Lua state (out of memory)");
    return false;
  }
  S.L = L;
  start_budget(BUDGET_LOAD, TIME_LOAD_MS);
  lua_pushcfunction(L, setup_body);
  if (lua_pcall(L, 0, 0, 0) != LUA_OK) return fail_load(L);
  if (luaL_loadbufferx(L, source, size, "=main.lua", "t") != LUA_OK) return fail_load(L);
  if (lua_pcall(L, 0, 0, 0) != LUA_OK) return fail_load(L);
  lua_pushcfunction(L, init_body);
  if (lua_pcall(L, 0, 0, 0) != LUA_OK) return fail_load(L);
  return true;
}

static int tick_body(lua_State *L) {
  if (raw_global(L, "update") != LUA_TFUNCTION)
    return luaL_error(L, "pack has no update() function");
  raw_global(L, "ui");
  lua_call(L, 1, 1);
  if (!lua_istable(L, -1)) return luaL_error(L, "update() must return a table");
  return 1;
}

char *sd_script_tick(int64_t frame) {
  S.last_error[0] = '\0';
  if (!S.L) {
    set_error("no script loaded");
    return NULL;
  }
  lua_State *L = S.L;
  S.frame = frame;
  lua_settop(L, 0);
  lua_pushcfunction(L, tick_body);
  start_budget(BUDGET_TICK, TIME_TICK_MS);
  if (lua_pcall(L, 0, 1, 0) != LUA_OK) {
    set_error_from(L);
    lua_settop(L, 0);
    return NULL;
  }
  return pop_json(L, "update()");
}

struct action_call {
  const char *name;
  sd_push_fn push;
  void *userdata;
  int nargs;
};

static int action_body(lua_State *L) {
  struct action_call *c = lua_touserdata(L, 1);
  lua_settop(L, 0);
  if (raw_global(L, "actions") != LUA_TTABLE)
    return luaL_error(L, "pack has no 'actions' table (for '%s')", c->name);
  lua_pushstring(L, c->name);
  if (lua_rawget(L, 1) != LUA_TFUNCTION)
    return luaL_error(L, "pack has no actions.%s() function", c->name);
  lua_remove(L, 1);
  luaL_checkstack(L, c->nargs, "too many action arguments");
  if (c->push && c->nargs > 0) c->push(L, c->userdata);
  if (lua_gettop(L) != 1 + c->nargs)
    return luaL_error(L, "action '%s' got the wrong number of arguments", c->name);
  lua_call(L, c->nargs, 1);
  return 1;
}

char *sd_script_action(const char *name, sd_push_fn push_args, void *userdata, int nargs,
                       const char *deny_reason) {
  S.last_error[0] = '\0';
  if (!S.L) {
    set_error("no script loaded");
    return NULL;
  }
  lua_State *L = S.L;
  lua_settop(L, 0);
  int count = nargs < 0 ? 0 : (nargs > ACTION_MAX_ARGS ? ACTION_MAX_ARGS : nargs);
  struct action_call c = {name, push_args, userdata, push_args ? count : 0};
  lua_pushcfunction(L, action_body);
  lua_pushlightuserdata(L, &c);
  start_budget(BUDGET_TICK, TIME_TICK_MS);
  /* The window is open for exactly this protected call; lua_pcall returns on success and on every
   * error. */
  S.write_window = deny_reason == NULL;
  S.deny_reason = deny_reason;
  S.action_bytes_left = SD_SCRIPT_WRITE_MAX_PER_ACTION;
  int status = lua_pcall(L, 1, 1, 0);
  S.write_window = false;
  S.deny_reason = NULL;
  S.action_bytes_left = 0;
  if (status != LUA_OK) {
    set_error_from(L);
    lua_settop(L, 0);
    return NULL;
  }
  if (!lua_istable(L, -1)) {
    lua_settop(L, 0);
    return NULL;
  }
  return pop_json(L, "action");
}

struct push_call {
  sd_push_fn push;
  void *userdata;
};

static int ui_body(lua_State *L) {
  struct push_call *c = lua_touserdata(L, 1);
  lua_settop(L, 0);
  c->push(L, c->userdata);
  if (!lua_istable(L, 1)) return luaL_error(L, "ui must be a table");
  lua_pushglobaltable(L);
  lua_pushliteral(L, "ui");
  lua_pushvalue(L, 1);
  lua_rawset(L, -3); /* raw: past a strict-mode _G's __newindex */
  return 0;
}

static bool run_push(lua_CFunction body, sd_push_fn push, void *userdata) {
  S.last_error[0] = '\0';
  if (!S.L) {
    set_error("no script loaded");
    return false;
  }
  struct push_call c = {push, userdata};
  lua_settop(S.L, 0);
  lua_pushcfunction(S.L, body);
  lua_pushlightuserdata(S.L, &c);
  start_budget(BUDGET_TICK, TIME_TICK_MS);
  if (lua_pcall(S.L, 1, 0, 0) != LUA_OK) {
    set_error_from(S.L);
    lua_settop(S.L, 0);
    return false;
  }
  return true;
}

bool sd_script_set_ui(sd_push_fn push_table, void *userdata) {
  return run_push(ui_body, push_table, userdata);
}

static int store_load_body(lua_State *L) {
  struct push_call *c = lua_touserdata(L, 1);
  lua_settop(L, 0);
  c->push(L, c->userdata); /* 1: the loaded table */
  if (!lua_istable(L, 1)) return luaL_error(L, "store must be a table");
  lua_newtable(L); /* 2: the new store */
  int count = 0;
  lua_pushnil(L);
  while (lua_next(L, 1) != 0) {
    if (count < SD_STORE_MAX_KEYS && lua_type(L, -2) == LUA_TSTRING && !lua_isnil(L, -1) &&
        store_value_problem(L, -1) == NULL) {
      size_t klen;
      const char *key = lua_tolstring(L, -2, &klen);
      if (store_valid_key(key, klen)) {
        lua_pushvalue(L, -2);
        lua_pushvalue(L, -2);
        lua_rawset(L, 2);
        count++;
      }
    }
    lua_pop(L, 1);
  }
  if (json_size(L, 2) > SD_STORE_MAX_BYTES) {
    lua_pop(L, 1);
    lua_newtable(L);
  }
  lua_setfield(L, LUA_REGISTRYINDEX, STORE_KEY);
  return 0;
}

bool sd_script_store_load(sd_push_fn push_table, void *userdata) {
  return run_push(store_load_body, push_table, userdata);
}

static int store_get_body(lua_State *L) {
  lua_getfield(L, LUA_REGISTRYINDEX, STORE_KEY);
  return 1;
}

char *sd_script_store_take(void) {
  if (!S.L || !S.store_dirty) return NULL;
  lua_settop(S.L, 0);
  start_budget(BUDGET_TICK, TIME_TICK_MS); /* the JSON walk is charged; the last call's is spent */
  lua_pushcfunction(S.L, store_get_body);
  if (lua_pcall(S.L, 0, 1, 0) != LUA_OK) {
    set_error_from(S.L);
    lua_settop(S.L, 0);
    return NULL;
  }
  char *json = pop_json(S.L, "store");
  if (json) S.store_dirty = false;
  return json;
}
