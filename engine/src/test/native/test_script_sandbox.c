#include <lua.h>
#include <stdlib.h>
#include <sys/stat.h>

#include "script_fixture.h"

int sd_test_failures = 0;

static void push_ui(lua_State *L, void *ud) {
  (void)ud;
  lua_createtable(L, 0, 1);
  lua_pushliteral(L, "items");
  lua_setfield(L, -2, "page");
}

static void push_args(lua_State *L, void *ud) {
  (void)ud;
  lua_pushinteger(L, 2);
  lua_pushinteger(L, 3);
}

static void forbidden_globals_are_gone(void) {
  CHECK_JSON(
      fx_eval("tostring(io), tostring(os), tostring(debug), tostring(package), tostring(require), "
              "tostring(load), tostring(loadfile), tostring(dofile), tostring(collectgarbage), "
              "tostring(print), tostring(warn), tostring(coroutine), tostring(string.dump)",
              SD_CART_NONE),
      "{\"r\":[\"nil\",\"nil\",\"nil\",\"nil\",\"nil\",\"nil\",\"nil\",\"nil\",\"nil\",\"nil\","
      "\"nil\",\"nil\",\"nil\"]}");
  CHECK_JSON(fx_eval("type(string.format), type(math.floor), type(table.insert), type(utf8.char), "
                     "type(pack.require), type(log), type(emu.frame)",
                     SD_CART_NONE),
             "{\"r\":[\"function\",\"function\",\"function\",\"function\",\"function\","
             "\"function\",\"function\"]}");
}

static void budgets_stop_runaway_code(void) {
  CHECK(fx_load("n = 0 function update() n = n + 1 if n == 1 then while true do end end "
                "return { n = n } end",
                SD_CART_NONE, NULL));
  CHECK(fx_tick(0) == NULL);
  CHECK_ERROR_HAS("script exceeded");  /* the budget, or the clock on a slow machine */
  CHECK_JSON(fx_tick(1), "{\"n\":2}"); /* the state survives an aborted call */

  CHECK(fx_load("function update() local s = string.rep('a', 30000) s:find('.-.-.-.-.-.-b') "
                "return {} end",
                SD_CART_NONE, NULL));
  CHECK(fx_tick(0) == NULL);
  CHECK_ERROR_HAS("time limit");

  CHECK(!sd_script_load("while true do end", "."));
  CHECK_ERROR_HAS("instruction budget");
  CHECK(!sd_script_loaded());

  CHECK(fx_load("function update() local s = string.rep('x', 32 * 1024 * 1024) return {} end",
                SD_CART_NONE, NULL));
  CHECK(fx_tick(0) == NULL);
  CHECK_ERROR_HAS("memory");
}

static void errors_are_reported(void) {
  CHECK(fx_load("function update() error('boom') end", SD_CART_NONE, NULL));
  CHECK(fx_tick(0) == NULL);
  CHECK_ERROR_HAS("boom");
  CHECK(fx_load("x = 1", SD_CART_NONE, NULL));
  CHECK(fx_tick(0) == NULL);
  CHECK_ERROR_HAS("no update()");
  CHECK(fx_load("function update() return 5 end", SD_CART_NONE, NULL));
  CHECK(fx_tick(0) == NULL);
  CHECK_ERROR_HAS("must return a table");
  CHECK(!sd_script_load("this is not lua", "."));
  CHECK(strlen(sd_script_last_error()) > 0);
  CHECK(!sd_script_load("function init() error('bad init') end", "."));
  CHECK_ERROR_HAS("bad init");
  CHECK(!sd_script_load("\x1bLua", ".")); /* binary chunks are refused */
  /* Error text quoting pack bytes is made safe for JNI's NewStringUTF: '?' for anything but valid
   * 1-3 byte UTF-8 (no overlongs, surrogates or 4-byte sequences). */
  CHECK(fx_load("function update() "
                "error('a\\255\\237\\160\\128\\240\\159\\152\\128\\192\\128\\195\\169z', 0) end",
                SD_CART_NONE, NULL));
  CHECK(fx_tick(0) == NULL);
  CHECK(strcmp(sd_script_last_error(), "a??????????\xc3\xa9z") == 0);
  /* A strict-mode _G (raising on unknown globals) doesn't break the engine's lookups of
   * init/update/ui. */
  CHECK(fx_load("setmetatable(_G, { __index = function(_, k) error('undefined ' .. k) end }) "
                "function update() return { ok = true } end",
                SD_CART_NONE, NULL));
  CHECK_JSON(fx_tick(0), "{\"ok\":true}");
}

static void update_results_become_json(void) {
  CHECK_JSON(fx_eval("'a\"b\\n'", SD_CART_NONE), "{\"r\":[\"a\\\"b\\n\"]}");
  CHECK_JSON(fx_eval("1, 2.5, true, 'x', {}", SD_CART_NONE), "{\"r\":[1,2.5,true,\"x\",{}]}");
  CHECK_JSON(fx_eval("'\\255'", SD_CART_NONE), "{\"r\":[\"\\ufffd\"]}");
  CHECK_JSON(fx_eval("1/0, 0/0", SD_CART_NONE), "{\"r\":[null,null]}");
}

static void ui_frame_and_actions(void) {
  CHECK(fx_load("function update(ui) return { p = ui.page, f = nil } end "
                "actions = {} function actions.add(a, b) return { set = { v = a + b } } end "
                "function actions.quiet() end",
                SD_CART_NONE, NULL));
  CHECK(sd_script_set_ui(push_ui, NULL));
  CHECK_JSON(fx_tick(0), "{\"p\":\"items\"}");
  char *json = sd_script_action("add", push_args, NULL, 2, NULL);
  CHECK_JSON(json, "{\"set\":{\"v\":5}}");
  free(json);
  CHECK(fx_action("quiet", NULL) == NULL);
  CHECK(strlen(sd_script_last_error()) == 0);
  CHECK(fx_action("nope", NULL) == NULL);
  CHECK_ERROR_HAS("no actions.nope");

  CHECK(fx_load("function update() return { f = emu.frame() } end", SD_CART_NONE, NULL));
  CHECK_JSON(fx_tick(77), "{\"f\":77}");
}

/* Hardening beyond gba-duo: ways untrusted code could outrun or escape the budgets. */
static void budgets_cannot_be_dodged(void) {
  /* pcall/xpcall can't swallow a budget abort, nor can an xpcall message handler keep running. */
  CHECK(fx_load("function update() while true do pcall(function() while true do end end) end end",
                SD_CART_NONE, NULL));
  CHECK(fx_tick(0) == NULL);
  CHECK_ERROR_HAS("script exceeded");
  CHECK(fx_load("local function spin() while true do end end "
                "function update() while true do xpcall(spin, spin) end end",
                SD_CART_NONE, NULL));
  CHECK(fx_tick(0) == NULL);
  CHECK_ERROR_HAS("script exceeded");
  /* Ordinary errors are still catchable. */
  CHECK_JSON(fx_eval("pcall(error, 'x'), select(2, pcall(error, 'x', 0)), xpcall(error, "
                     "function(m) return m end)",
                     SD_CART_NONE),
             "{\"r\":[false,\"x\",false]}");

  /* Finalizers run with hooks off (lgc.c GCTM), so __gc is refused outright. */
  CHECK(!sd_script_load("setmetatable({}, { __gc = function() while true do end end })", "."));
  CHECK_ERROR_HAS("__gc");
  CHECK_JSON(
      fx_eval("getmetatable(setmetatable({}, { __index = { a = 1 } })).__index.a", SD_CART_NONE),
      "{\"r\":[1]}");

  /* C loops whose cost isn't visible to the count hook. */
  CHECK(fx_load("function update() string.rep('', math.maxinteger) return {} end", SD_CART_NONE,
                NULL));
  CHECK(fx_tick(0) == NULL);
  CHECK_ERROR_HAS("instruction budget");
  CHECK(fx_load("function update() table.move({}, 1, math.maxinteger - 1, 2) return {} end",
                SD_CART_NONE, NULL));
  CHECK(fx_tick(0) == NULL);
  CHECK_ERROR_HAS("instruction budget");
  CHECK(fx_load("local s = string.rep('a', 6000000) local p = string.rep('a', 3000000) .. 'b' "
                "function update() s:find(p, 1, true) return {} end",
                SD_CART_NONE, NULL));
  CHECK(fx_tick(0) == NULL);
  CHECK_ERROR_HAS("time limit");
  CHECK_JSON(
      fx_eval("('hello'):find('l'), ('a.b'):find('.', 1, true), ('abc'):find('c', -1), "
              "tostring(('abc'):find('x')), ('abc'):find('', 10) == nil, ('abc'):find('', 4)",
              SD_CART_NONE),
      "{\"r\":[3,2,3,\"nil\",true,4,3]}");
  /* The plain search agrees with Lua's matcher (an escaped pattern goes through the original). */
  CHECK_JSON(
      fx_eval(
          "(function() local bad = 0 "
          "local hay = { '', 'a', 'abcabc', 'aaab', 'x.y.z', 'ab\\0cd\\0', 12345 } "
          "local needles = { '', 'a', 'abc', 'bc', 'aab', '.', 'z', '\\0c', 'abcabcd', 34 } "
          "for _, h in ipairs(hay) do for _, n in ipairs(needles) do for init = -8, 8 do "
          "  local e = tostring(n):gsub('%W', '%%%0') "
          "  local a1, a2 = string.find(h, n, init, true) local b1, b2 = string.find(h, e, init) "
          "  if a1 ~= b1 or a2 ~= b2 then bad = bad + 1 end "
          "end end end return bad end)()",
          SD_CART_NONE),
      "{\"r\":[0]}");
  CHECK_JSON(
      fx_eval("string.upper('ab'), ('x'):rep(3, ','), table.concat({ 1, 2 }, '-')", SD_CART_NONE),
      "{\"r\":[\"AB\",\"x,x,x\",\"1-2\"]}");
  CHECK(fx_eval("string.upper()", SD_CART_NONE) == NULL);
  CHECK_ERROR_HAS("'string.upper'"); /* wrapped functions keep their names in errors */

  /* Results that would serialise to an enormous (cyclic or shared) document fail instead of eating
   * memory. */
  CHECK(fx_load("local t = {} for i = 1, 40 do t[i] = t end function update() return { t = t } end",
                SD_CART_NONE, NULL));
  CHECK(fx_tick(0) == NULL);
  CHECK_ERROR_HAS("could not be converted");
  /* Past the step cap (100k visits) quickly and far from the clock: 200 x 1000 entries skipped as
   * non-string keys, about a millisecond of work. */
  CHECK(fx_load(
      "local wide = {} for i = 1, 1000 do wide[i + 0.5] = i end "
      "local t = {} for i = 1, 200 do t[i] = wide end function update() return { t = t } end",
      SD_CART_NONE, NULL));
  CHECK(fx_tick(0) == NULL);
  CHECK(strcmp(sd_script_last_error(), "update() result could not be converted (too large?)") == 0);

  /* An action pushing a different number of arguments than announced is refused. */
  CHECK(fx_load("actions = {} function actions.a(x) return { x = x } end", SD_CART_NONE, NULL));
  CHECK(sd_script_action("a", push_args, NULL, 1, NULL) == NULL);
  CHECK_ERROR_HAS("arguments");
}

/* Review follow-ups (M1, M2, M4, M6). */
static void minor_hardening(void) {
  /* M1: library work proportional to argument bytes is charged (bytes / 16): 64 calls over 64 KiB
   * cost 64 * 4096 units on top of 750k burnt at once by string.rep('') (pre-charged). */
  CHECK(fx_load("local s = string.rep('a', 65536) "
                "function update() for i = 1, 64 do utf8.len(s) end "
                "string.rep('', 750000) return {} end",
                SD_CART_NONE, NULL));
  CHECK(fx_tick(0) == NULL);
  CHECK_ERROR_HAS(
      "script exceeded"); /* the budget (or the clock on a loaded machine); fits uncharged */
  /* Control: the same calls on a short string, and the same burn, fit. */
  CHECK(fx_load("local s = 'a' function update() for i = 1, 64 do utf8.len(s) end "
                "string.rep('', 750000) return {} end",
                SD_CART_NONE, NULL));
  CHECK_JSON(fx_tick(0), "{}");

  /* M2: the engine reads `actions` and writes `ui` raw, past _G/actions metamethods. */
  CHECK(fx_load("actions = setmetatable({}, { __index = function() error('boom') end }) "
                "function update(ui) return { p = rawget(_G, 'ui').page } end "
                "setmetatable(_G, { __newindex = function() error('no globals') end, "
                "  __index = function() error('undefined') end })",
                SD_CART_NONE, NULL));
  CHECK(fx_action("x", NULL) == NULL);
  CHECK_ERROR_HAS("no actions.x");
  CHECK(sd_script_set_ui(push_ui, NULL));
  CHECK_JSON(fx_tick(0), "{\"p\":\"items\"}");

  /* M4: a pack folder path that doesn't fit is refused, not truncated. */
  char dir[1100];
  memset(dir, 'd', sizeof(dir) - 1);
  dir[sizeof(dir) - 1] = '\0';
  CHECK(!sd_script_load("x = 1", dir));
  CHECK_ERROR_HAS("too long");

  /* M6: no heap addresses: tostring/%s show a per-state id, %p is refused, randomseed returns
   * nothing. */
  CHECK_JSON(fx_eval("tostring({}):find('0x') == nil, tostring(nil) == 'nil', "
                     "(function() local t = {} return tostring(t) == tostring(t) end)(), "
                     "tostring({}) ~= tostring({}), tostring({}):match('^table: %x+$') ~= nil, "
                     "string.format('%s', math.floor):match('^function: ') ~= nil, "
                     "select('#', math.randomseed()), select('#', math.randomseed(1, 2))",
                     SD_CART_NONE),
             "{\"r\":[true,true,true,true,true,true,0,0]}");
  /* N4: math.random is seeded from the per-load secret, not time and the lua_State address: two
   * loads in a row (same second, same address) draw different numbers. */
  char first[64] = "";
  const char *r1 = fx_eval("tostring(math.random(0))", SD_CART_NONE);
  if (r1) snprintf(first, sizeof(first), "%s", r1);
  const char *r2 = fx_eval("tostring(math.random(0))", SD_CART_NONE);
  CHECK(r1 && r2 && strcmp(first, r2) != 0);
  const char *r3 =
      fx_eval("(function() math.randomseed() return tostring(math.random(0)) end)()", SD_CART_NONE);
  CHECK(r3 && strcmp(first, r3) != 0);
  CHECK(fx_eval("string.format('%p', {})", SD_CART_NONE) == NULL);
  CHECK_ERROR_HAS("%p");
  CHECK(fx_eval("string.format('%-10p', {})", SD_CART_NONE) == NULL);
  CHECK_JSON(fx_eval("string.format('%%p %d', 5)", SD_CART_NONE), "{\"r\":[\"%p 5\"]}");
}

static void pack_require_loads_pack_modules(void) {
  const char *dir = "script_pack_tmp";
  mkdir(dir, 0755); /* may already exist */
  FILE *f = fopen("script_pack_tmp/util.lua", "w");
  CHECK(f != NULL);
  if (f) {
    fputs("return { x = 7 }", f);
    fclose(f);
  }
  CHECK(fx_load("local u = pack.require('util') local again = pack.require('util') "
                "function update() return { x = u.x, same = (u == again) } end",
                SD_CART_NONE, dir));
  const char *json = fx_tick(0);
  CHECK(json && strstr(json, "\"x\":7") && strstr(json, "\"same\":true"));
  CHECK(!sd_script_load("pack.require('../etc')", dir));
  CHECK_ERROR_HAS("invalid module name");
  CHECK(!sd_script_load("pack.require('missing')", dir));
  CHECK_ERROR_HAS("no such module");
  CHECK(!sd_script_load("pack.require(string.rep('a', 65))", dir));
  CHECK_ERROR_HAS("invalid module name");
  CHECK(!sd_script_load("pack.require('a/b')", dir));
  CHECK_ERROR_HAS("invalid module name");
}

int main(void) {
  fx_reset(0, 0);
  forbidden_globals_are_gone();
  budgets_stop_runaway_code();
  errors_are_reported();
  update_results_become_json();
  ui_frame_and_actions();
  budgets_cannot_be_dodged();
  minor_hardening();
  pack_require_loads_pack_modules();
  sd_script_unload();
  CHECK(!sd_script_loaded());
  TEST_EXIT("script_sandbox");
}
