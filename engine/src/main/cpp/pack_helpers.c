/* Decoding helpers for pack scripts: packed BCD, bit fields, text, and edge detection. */
#include <lauxlib.h>
#include <string.h>

#include "pack_internal.h"

#define BCD_MAX_BYTES 8
#define BITS_MAX_BYTES 512
#define TEXT_MAX 4096
#define EDGE_KEY "sd.edge"

static int nil_reason(lua_State *L, const char *why) {
  lua_pushnil(L);
  lua_pushstring(L, why);
  return 2;
}

/* The byte at bus address [addr] + [i] (0 <= i < a few KiB); false when unmapped or out of the
 * 24-bit bus, checked before adding so a huge [addr] can't overflow. */
static bool read_at(lua_Integer addr, lua_Integer i, uint8_t *out) {
  if (addr < 0 || addr > 0xFFFFFF || i < 0 || i > 0xFFFFFF - addr) return false;
  return sd_pack_read8((uint32_t)(addr + i), out);
}

static bool bcd_pair(unsigned v, lua_Integer *out) {
  unsigned hi = v >> 4, lo = v & 0x0Fu;
  if (hi > 9 || lo > 9) return false;
  *out = (lua_Integer)hi * 10 + (lua_Integer)lo;
  return true;
}

/* bcd.byte(v): one packed-BCD byte (0x42 -> 42), or nil when v isn't one. */
static int l_bcd_byte(lua_State *L) {
  lua_Integer v = luaL_checkinteger(L, 1);
  lua_Integer out = 0;
  if (v < 0 || v > 0xFF || !bcd_pair((unsigned)v, &out)) {
    lua_pushnil(L);
    return 1;
  }
  lua_pushinteger(L, out);
  return 1;
}

/* bcd.read(addr, n [, "le"|"be"]): n packed-BCD bytes as one number, lowest digits first unless
 * "be". */
static int l_bcd_read(lua_State *L) {
  lua_Integer addr = luaL_checkinteger(L, 1);
  lua_Integer n = luaL_checkinteger(L, 2);
  const char *order = luaL_optstring(L, 3, "le");
  if (n < 1 || n > BCD_MAX_BYTES) return luaL_error(L, "bcd.read: 1 to %d bytes", BCD_MAX_BYTES);
  bool big_endian = strcmp(order, "be") == 0;
  if (!big_endian && strcmp(order, "le") != 0)
    return luaL_error(L, "bcd.read: order is 'le' or 'be'");
  lua_Integer value = 0;
  for (lua_Integer i = 0; i < n; i++) {
    lua_Integer at = big_endian ? i : n - 1 - i; /* most significant byte first */
    uint8_t b = 0;
    if (!read_at(addr, at, &b)) return nil_reason(L, "unmapped");
    lua_Integer pair = 0;
    if (!bcd_pair(b, &pair)) return nil_reason(L, "not BCD");
    value = value * 100 + pair;
  }
  lua_pushinteger(L, value);
  return 1;
}

static int l_bits_test(lua_State *L) {
  lua_Integer v = luaL_checkinteger(L, 1);
  lua_Integer i = luaL_checkinteger(L, 2);
  if (i < 0 || i > 63) return luaL_argerror(L, 2, "bit index is 0 to 63");
  lua_pushboolean(L, (int)(((lua_Unsigned)v >> i) & 1u));
  return 1;
}

static int l_bits_field(lua_State *L) {
  lua_Integer v = luaL_checkinteger(L, 1);
  lua_Integer lo = luaL_checkinteger(L, 2);
  lua_Integer width = luaL_checkinteger(L, 3);
  if (lo < 0 || lo > 63) return luaL_argerror(L, 2, "low bit is 0 to 63");
  if (width < 1 || width > 32) return luaL_argerror(L, 3, "width is 1 to 32");
  lua_Unsigned mask = ((lua_Unsigned)1 << width) - 1u;
  lua_pushinteger(L, (lua_Integer)(((lua_Unsigned)v >> lo) & mask));
  return 1;
}

static int l_bits_count(lua_State *L) {
  lua_Unsigned v = (lua_Unsigned)luaL_checkinteger(L, 1);
  lua_Integer n = 0;
  while (v) {
    v &= v - 1u;
    n++;
  }
  lua_pushinteger(L, n);
  return 1;
}

/* bits.list(addr, nBytes): indices of the set bits, byte k bit j -> k*8+j. */
static int l_bits_list(lua_State *L) {
  lua_Integer addr = luaL_checkinteger(L, 1);
  lua_Integer n = luaL_checkinteger(L, 2);
  if (n < 1 || n > BITS_MAX_BYTES) return luaL_error(L, "bits.list: 1 to %d bytes", BITS_MAX_BYTES);
  sd_pack_charge(L, (size_t)n * 8u);
  lua_newtable(L);
  lua_Integer next = 1;
  for (lua_Integer k = 0; k < n; k++) {
    uint8_t b = 0;
    if (!read_at(addr, k, &b)) return nil_reason(L, "unmapped");
    for (int j = 0; j < 8; j++) {
      if (b & (1u << j)) {
        lua_pushinteger(L, k * 8 + j);
        lua_rawseti(L, -2, next++);
      }
    }
  }
  return 1;
}

/* text.ascii(addr, n): printable ASCII up to the first NUL ('?' for other bytes), trailing spaces
 * trimmed. */
static int l_text_ascii(lua_State *L) {
  lua_Integer addr = luaL_checkinteger(L, 1);
  lua_Integer n = luaL_checkinteger(L, 2);
  if (n < 0 || n > 256) return luaL_error(L, "text.ascii: 0 to 256 bytes");
  unsigned char out[256];
  size_t len = 0;
  for (lua_Integer i = 0; i < n; i++) {
    uint8_t c = 0;
    if (!read_at(addr, i, &c)) return nil_reason(L, "unmapped");
    if (c == 0) break;
    out[len++] = (c >= 0x20 && c < 0x7F) ? c : (unsigned char)'?';
  }
  while (len > 0 && out[len - 1] == ' ') len--;
  lua_pushlstring(L, (const char *)out, len);
  return 1;
}

/* text.decode(bytes, map [, stop]): each byte through map[byte] (a string; '?' when missing), up to
 * [stop]. */
static int l_text_decode(lua_State *L) {
  size_t n = 0;
  const char *bytes = luaL_checklstring(L, 1, &n);
  luaL_checktype(L, 2, LUA_TTABLE);
  lua_Integer stop = luaL_optinteger(L, 3, -1);
  if (n > TEXT_MAX) return luaL_error(L, "text.decode: at most %d bytes", TEXT_MAX);
  sd_pack_charge(L, n);
  luaL_Buffer buf;
  luaL_buffinit(L, &buf);
  for (size_t i = 0; i < n; i++) {
    unsigned char c = (unsigned char)bytes[i];
    if ((lua_Integer)c == stop) break;
    if (lua_rawgeti(L, 2, c) == LUA_TSTRING) {
      luaL_addvalue(&buf);
    } else {
      lua_pop(L, 1);
      luaL_addchar(&buf, '?');
    }
  }
  luaL_pushresult(&buf);
  return 1;
}

/* edge(name, cond): "rose" when cond turned true since the last call with [name], "fell" when it
 * turned false. */
static int l_edge(lua_State *L) {
  const char *name = luaL_checkstring(L, 1);
  int now = lua_toboolean(L, 2);
  if (lua_getfield(L, LUA_REGISTRYINDEX, EDGE_KEY) != LUA_TTABLE) {
    lua_pop(L, 1);
    lua_newtable(L);
    lua_pushvalue(L, -1);
    lua_setfield(L, LUA_REGISTRYINDEX, EDGE_KEY);
  }
  lua_getfield(L, -1, name);
  int before = lua_toboolean(L, -1);
  lua_pop(L, 1);
  lua_pushboolean(L, now);
  lua_setfield(L, -2, name);
  if (now && !before) {
    lua_pushliteral(L, "rose");
  } else if (!now && before) {
    lua_pushliteral(L, "fell");
  } else {
    lua_pushnil(L);
  }
  return 1;
}

void sd_pack_register_helpers(lua_State *L) {
  static const luaL_Reg bcd[] = {{"byte", l_bcd_byte}, {"read", l_bcd_read}, {NULL, NULL}};
  luaL_newlib(L, bcd);
  lua_setglobal(L, "bcd");
  static const luaL_Reg bits[] = {{"test", l_bits_test},
                                  {"field", l_bits_field},
                                  {"count", l_bits_count},
                                  {"list", l_bits_list},
                                  {NULL, NULL}};
  luaL_newlib(L, bits);
  lua_setglobal(L, "bits");
  static const luaL_Reg text[] = {{"ascii", l_text_ascii}, {"decode", l_text_decode}, {NULL, NULL}};
  luaL_newlib(L, text);
  lua_setglobal(L, "text");
  lua_pushcfunction(L, l_edge);
  lua_setglobal(L, "edge");
}
