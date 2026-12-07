/* Work in C that the count hook never sees: each case must end with a budget
 * error (or succeed) quickly instead of stalling the emulation thread. Before
 * the fixes these took seconds to minutes (security review of Plan 4b, probes
 * pb1-pb4, hash*, eph*, json2). */
#include <time.h>

#include "script_fixture.h"

int sd_test_failures = 0;

static double now_ms(void) {
  struct timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return (double)t.tv_sec * 1e3 + (double)t.tv_nsec / 1e6;
}

/* Loads [source] and ticks once; checks the tick ends within [max_ms] and its
 * error contains [error] (NULL: the tick must succeed). */
static void tick_case(const char *name, const char *source, const char *error, double max_ms) {
  if (!fx_load(source, SD_CART_NONE, NULL)) {
    fprintf(stderr, "%s: load failed\n", name);
    sd_test_failures++;
    return;
  }
  double t0 = now_ms();
  const char *json = fx_tick(0);
  double took = now_ms() - t0;
  printf("%s: tick %.1f ms (%s)\n", name, took, json ? "ok" : sd_script_last_error());
  if (took > max_ms) {
    fprintf(stderr, "%s: took %.1f ms (limit %.0f)\n", name, took, max_ms);
    sd_test_failures++;
  }
  if (error) {
    CHECK(json == NULL);
    CHECK_ERROR_HAS(error);
  } else {
    CHECK(json != NULL);
  }
}

/* C1: scanning loops inside one pattern step (max_expand over a long bracket
 * class, %b). */
static void pattern_steps_are_metered(void) {
  tick_case("bracket class",
            "local s, p function init() s = string.rep('a', 1 << 18) "
            "p = '[' .. string.rep('b', 4000) .. 'a]*c' end "
            "function update() return { s:find(p) } end",
            "time limit", 200);
  tick_case("balance",
            "local s function init() s = string.rep('(', 4 << 20) end "
            "function update() return { s:find('%b()') } end",
            "time limit", 200);
  tick_case("frontier",
            "local s, p function init() s = string.rep('a', 1 << 16) "
            "p = '%f[' .. string.rep('b', 4000) .. ']' end "
            "function update() return { s:find(p) } end",
            "time limit", 200);
  /* Patterns are capped at 4 KiB (a plain find isn't a pattern). */
  const char *long_pattern = "local p = string.rep('a', 4097) .. '.' ";
  char source[512];
  const char *calls[] = {"('a'):find(p)", "('a'):match(p)", "('a'):gmatch(p)", "('a'):gsub(p, '')"};
  for (size_t i = 0; i < sizeof(calls) / sizeof(calls[0]); i++) {
    snprintf(source, sizeof(source), "%s function update() local x = %s return {} end",
             long_pattern, calls[i]);
    tick_case(calls[i], source, "pattern too long", 500);
  }
  tick_case("plain find of a long needle",
            "function update() return { (string.rep('a', "
            "9000)):find(string.rep('a', 5000), 1, "
            "true) } end",
            NULL, 500);
}

/* C2: integer keys chosen to collide under stock Lua's n % ((size-1)|1). */
static void integer_keys_do_not_collide(void) {
  double t0 = now_ms();
  CHECK(fx_load("local t = {} function init() for i = 1, 70000 do t[i * "
                "131071] = true end "
                "for i = 1, 70000 do t[i * 131071 + 0.5] = true end end "
                "function update() return { n = t[131071 * 5] } end",
                SD_CART_NONE, NULL));
  double took = now_ms() - t0;
  printf("int keys: load %.1f ms\n", took);
  CHECK(took < 250);
  CHECK_JSON(fx_tick(0), "{\"n\":true}");
}

/* C3: an ephemeron chain made the atomic GC phase quadratic; weak keys are now
 * strong. */
static void weak_keys_are_strong(void) {
  tick_case("ephemeron chain",
            "init = function() local wk = setmetatable({}, { __mode = 'k' }) "
            "local keys = {} "
            "for i = 1, 60000 do keys[i] = {} end "
            "for i = 60000, 2, -1 do local j = math.random(i) keys[i], keys[j] "
            "= keys[j], keys[i] end "
            "for i = 1, 59999 do wk[keys[i]] = keys[i + 1] end root = keys[1] "
            "holder = wk end "
            "function update() local x = {} for i = 1, 20000 do x[i] = {} end "
            "return {} end",
            NULL, 250);
  /* Weak values still work (20k allocations: ~100k instructions, well inside the budget). */
  CHECK(fx_load("local wv = setmetatable({}, { __mode = 'v' }) "
                "function update() wv[1] = {} local x = {} for i = 1, 20000 "
                "do x[i % 100] = {} end "
                "return { gone = wv[1] == nil } end",
                SD_CART_NONE, NULL));
  const char *json = fx_tick(0);
  CHECK(json != NULL);
}

/* I1: turning the result into JSON is charged to the call's budget. */
static void json_walk_is_charged(void) {
  /* update() burns 975k units at once (string.rep of '' is pre-charged per repetition, ~1 ms); the
   * 50k-entry walk (under the 100k step cap) takes it over, a few ms in all. */
  tick_case(
      "json walk",
      "init = function() local t = {} for i = 1, 50000 do t[i + 0.5] = true end big = { t } end "
      "function update() string.rep('', 975000) return { x = big } end",
      "converting the update() result: script exceeded", 200);
}

/* N2: gsub's replacement string was walked per match without a clock check (an empty match with
 * %0 copies nothing). */
static void gsub_replacement_is_metered(void) {
  tick_case("gsub %0 replacement",
            "local r function init() r = ('%0'):rep(1 << 20) end "
            "function update() local s = ('a'):rep(4096) return { #s:gsub('', r) } end",
            "script exceeded", 200);
  tick_case("gsub %0 replacement, x*",
            "local r function init() r = ('%0'):rep(3 << 20) end "
            "function update() local s = ('a'):rep(4096) return { #s:gsub('x*', r) } end",
            "script exceeded", 200);
  /* Table and function replacements stay metered (lookups through __index chains included). */
  tick_case("gsub table replacement through a chain",
            "local m function init() local base = { a = 'b' } for i = 1, 1990 do "
            "base = setmetatable({}, { __index = base }) end m = base end "
            "function update() local s = ('a'):rep(60000) return { #s:gsub('.', m) } end",
            "script exceeded", 200);
  tick_case("gsub function replacement",
            "function update() local s = ('a'):rep(60000) "
            "return { #s:gsub('.', function(c) for i = 1, 100 do end return c end) } end",
            "script exceeded", 200);
  CHECK_JSON(
      fx_eval("(('abc'):gsub('%w', '<%0>')), (('abc'):gsub('b', { b = 'B' }))", SD_CART_NONE),
      "{\"r\":[\"<a><b><c>\",\"aBc\"]}");
}

/* N3: float keys differing only in their low mantissa bits collided before the seed was applied. */
static void float_keys_do_not_collide(void) {
  double t0 = now_ms();
  CHECK(fx_load("local t = {} function init() for i = 1, 40000 do t[1 + i * 2^-45] = true end end "
                "function update() return { n = t[1 + 7 * 2^-45], z = t[-0.0], "
                "zz = (function() local u = { [0] = 'zero' } return u[-0.0] end)() } end",
                SD_CART_NONE, NULL));
  double took = now_ms() - t0;
  printf("float keys: load %.1f ms\n", took);
  CHECK(took < 250);
  const char *json = fx_tick(0);
  CHECK(json && strstr(json, "\"n\":true") && strstr(json, "\"zz\":\"zero\""));
}

/* N5: every hop of an __index/__newindex chain is charged, so table-library C loops (unpack,
 * move, sort, ...) over a long chain end with a budget error. */
static void metatable_chains_are_charged(void) {
  static const char chain[] = "local t function init() local base = {} for i = 1, 1990 do "
                              "base = setmetatable({}, { __index = base }) end t = base end ";
  char source[1024];
  snprintf(source, sizeof(source),
           "%s function update() return { select('#', table.unpack(t, 1, 400000)) } end", chain);
  tick_case("unpack through a chain", source, "script exceeded", 200);
  snprintf(source, sizeof(source),
           "%s function update() local b = {} table.move(t, 1, 400000, 1, b) return {} end", chain);
  tick_case("move through a chain", source, "script exceeded", 200);
  tick_case(
      "sort through a chain",
      "local t function init() local base = {} for i = 1, 8000 do base[i] = (i * 7919) % 8001 end "
      "for i = 1, 1990 do base = setmetatable({}, { __index = base }) end "
      "t = setmetatable({}, { __index = base, __len = function() return 8000 end }) end "
      "function update() table.sort(t) return {} end",
      "script exceeded", 200);
  tick_case("newindex chain",
            "local t function init() local base = {} for i = 1, 1990 do "
            "base = setmetatable({}, { __newindex = base }) end t = base end "
            "function update() table.move({ 1, 2, 3 }, 1, 400000, 1, t) return {} end",
            "script exceeded", 200);
  CHECK_JSON(fx_eval("setmetatable({}, { __index = setmetatable({}, { __index = { x = 5 } }) }).x",
                     SD_CART_NONE),
             "{\"r\":[5]}");
}

/* R1: table.sort with a C-function comparison (__lt = rawequal) never runs pack code, so the count
 * hook never fired: sort is pre-charged n*ceil(log2 n), and metamethod calls made from C are
 * charged one instruction each. */
static void sort_with_c_metamethods_is_charged(void) {
  tick_case("sort with a C __lt",
            "local a function init() local mt = { __lt = rawequal } a = {} "
            "for i = 1, 200000 do a[i] = setmetatable({}, mt) end end "
            "function update() table.sort(a) return {} end",
            "script exceeded", 200);
  tick_case("sort through a C-metamethod proxy",
            "local t function init() local mt = {} mt.__lt = rawequal mt.__index = getmetatable "
            "mt.__newindex = rawequal mt.__len = function() return 800000 end setmetatable(mt, mt) "
            "t = setmetatable({}, mt) end function update() table.sort(t) return {} end",
            "script exceeded", 200);
  /* Metamethod calls from C are charged on their own: 60k __index = rawequal calls from
   * table.unpack (60k units for results) plus 900k units burnt at once by string.rep('') fit
   * the budget only when the calls are free. */
  tick_case("C __index calls from unpack",
            "local t function init() t = setmetatable({}, { __index = rawequal }) end "
            "function update() local n = select('#', table.unpack(t, 1, 60000)) "
            "string.rep('', 900000) return { n } end",
            "script exceeded", 200);
  /* Control: the same unpack and burn from a plain table (no metamethod calls) fits. */
  tick_case("unpack control (no metamethods)",
            "local t function init() t = {} end "
            "function update() local n = select('#', table.unpack(t, 1, 60000)) "
            "string.rep('', 900000) return { n } end",
            NULL, 200);
  CHECK_JSON(
      fx_eval("(function() local t = { 3, 1, 2 } table.sort(t) return table.concat(t, ',') end)()",
              SD_CART_NONE),
      "{\"r\":[\"1,2,3\"]}");
}

/* X1: a self-referential __call (mt.__call = t) made luaD_precall loop through tryfuncTM, shifting
 * the arguments each hop (O(k^2)) with no hook: minutes before "stack overflow". Hops are now
 * charged and capped at 2000. */
static void call_chains_are_bounded(void) {
  static const char loop[] = "local mt = {} local t = setmetatable({}, mt) mt.__call = t ";
  char source[512];
  snprintf(source, sizeof(source), "%s function update() t() return {} end", loop);
  tick_case("__call loop in update", source, "'__call' chain too long", 200);
  snprintf(source, sizeof(source), "%s function update() return (t(1, 2, 3)) end", loop);
  tick_case("__call loop with arguments", source, "'__call' chain too long", 200);
  snprintf(source, sizeof(source), "%s function update() local ok, e = pcall(t) error(e, 0) end",
           loop);
  tick_case("__call loop called from C", source, "'__call' chain too long", 200);
  snprintf(source, sizeof(source),
           "%s function update() local o = setmetatable({}, { __index = function() return t end }) "
           "o.f() return {} end",
           loop);
  tick_case("__call loop through __index", source, "'__call' chain too long", 200);
  snprintf(source, sizeof(source),
           "%s function update() return { tostring(setmetatable({}, { __tostring = t })) } end",
           loop);
  tick_case("__call loop through __tostring", source, "'__call' chain too long", 200);
  snprintf(source, sizeof(source),
           "%s function update() return { (function() return t() end)() } end", loop);
  tick_case("__call loop as a tail call", source, "'__call' chain too long", 200);

  snprintf(source, sizeof(source),
           "%s function update() return {} end actions = { a = function() t() end }", loop);
  CHECK(fx_load(source, SD_CART_NONE, NULL));
  double t0 = now_ms();
  CHECK(fx_action("a", NULL) == NULL);
  double took = now_ms() - t0;
  printf("__call loop in an action: %.1f ms (%s)\n", took, sd_script_last_error());
  CHECK(took < 100);
  CHECK_ERROR_HAS("'__call' chain too long");

  /* k1: each hop is charged for the arguments it shifts (one unit per 4 slots): 5k arguments end
   * on the budget after ~800 hops. Uncharged, the call reached the 2000-hop cap instead. */
  CHECK(fx_load("local mt = {} local t = setmetatable({}, mt) mt.__call = t local args "
                "function init() args = {} for i = 1, 5000 do args[i] = i end end "
                "function update() t(table.unpack(args)) return {} end",
                SD_CART_NONE, NULL));
  t0 = now_ms();
  CHECK(fx_tick(0) == NULL);
  took = now_ms() - t0;
  printf("__call chain with 5k arguments: %.1f ms (%s)\n", took, sd_script_last_error());
  CHECK(took < 200);
  CHECK_ERROR_HAS("script exceeded");

  /* Ordinary callable tables still work, chained a few levels too. */
  CHECK_JSON(fx_eval("setmetatable({}, { __call = function(self, x) return x * 2 end })(21), "
                     "setmetatable({}, { __call = setmetatable({}, { __call = function(a, b, c) "
                     "return c end }) })('z')",
                     SD_CART_NONE),
             "{\"r\":[42,\"z\"]}");
}

/* N7: string -> number conversion (strtod/l_str2int, and tonumber's base path) ran over the
 * whole string in C: a 7 MiB numeral cost ~0.3-1.3 s per conversion. Strings longer than
 * 256 bytes are no longer numbers. */
static void long_numerals_are_not_numbers(void) {
  static const char ones[] = "local s function init() s = ('1'):rep(7 << 20) end ";
  char source[512];
  snprintf(source, sizeof(source),
           "%s function update() local n = 0 for i = 1, 1000 do if tonumber(s) then n = n + 1 end "
           "end return { n } end",
           ones);
  tick_case("n1 tonumber", source, NULL, 200);
  snprintf(source, sizeof(source),
           "local s function init() s = ('1'):rep(7 << 20) .. '.' end "
           "function update() local n = 0 for i = 1, 1000 do if tonumber(s) then n = n + 1 end "
           "end return { n } end");
  tick_case("n3 tonumber (float)", source, NULL, 200);
  snprintf(source, sizeof(source),
           "%s function update() local n = 0 for i = 1, 1000 do if tonumber(s, 10) then n = n + 1 "
           "end end return { n } end",
           ones);
  tick_case("n4 tonumber base 10", source, NULL, 200);
  snprintf(source, sizeof(source),
           "%s function update() local n = 0 for i = 1, 1000 do if math.tointeger(s) then "
           "n = n + 1 end end return { n } end",
           ones);
  tick_case("n5 math.tointeger", source, NULL, 200);
  snprintf(source, sizeof(source), "%s function update() while true do local _ = s + 0 end end",
           ones);
  tick_case("n6 arithmetic coercion", source, "attempt to add", 200);
  tick_case("n7 leading spaces",
            "local s function init() s = (' '):rep(7 << 20) .. '1' end "
            "function update() while true do local _ = s + 0 end end",
            "attempt to add", 200);
  /* Ordinary numeric strings still convert (whitespace, hex, exponents, bases, coercion). */
  CHECK_JSON(fx_eval("tonumber('  42  '), tonumber('0x1F'), tonumber(' 1e3 '), '10' + 1, "
                     "math.tointeger('7'), tonumber('ff', 16), tonumber((' '):rep(200) .. '5'), "
                     "string.format('%d', '12'), tostring(tonumber(('1'):rep(300))), "
                     "tostring(tonumber(('1'):rep(300), 10))",
                     SD_CART_NONE),
             "{\"r\":[42,31,1000,11,7,255,5,\"12\",\"nil\",\"nil\"]}");
}

/* Long-string comparisons (<, ==, equal-key lookups) are O(n) in C: above 4 KiB they are charged
 * one instruction per 64 bytes. After a 900k burn, ten 4 MiB comparisons (a few ms) go over the
 * budget; uncharged they fit. Budget-or-clock is accepted (a loaded machine can be slower); without
 * the charge the calls succeed. Controls show the burn and short-string comparisons fit. */
static void long_string_compares_are_charged(void) {
  static const char strings[] =
      "local a, b, t function init() a = ('x'):rep(4 << 20):sub(1, -2) .. 'y' "
      "b = a:sub(1, -2) .. 'y' t = { [a] = true } end ";
  static const char *const loops[][2] = {
      {"long-string <", "for i = 1, 10 do if b < a then end end"},
      {"long-string ==", "for i = 1, 10 do if a == b then end end"},
      {"long-string key lookup", "for i = 1, 10 do if t[b] then end end"},
  };
  char source[512];
  for (size_t i = 0; i < sizeof(loops) / sizeof(loops[0]); i++) {
    snprintf(source, sizeof(source), "%s function update() string.rep('', 900000) %s return {} end",
             strings, loops[i][1]);
    tick_case(loops[i][0], source, "script exceeded", 200);
  }
  snprintf(source, sizeof(source),
           "%s function update() string.rep('', 900000) local n = 0 "
           "for i = 1, 1000 do if ('x'):rep(100) < ('y'):rep(100) then n = n + 1 end end "
           "return { n } end",
           strings);
  tick_case("long-string control (burn and short compares)", source, NULL, 200);
}

int main(void) {
  fx_reset(0, 0);
  pattern_steps_are_metered();
  integer_keys_do_not_collide();
  weak_keys_are_strong();
  json_walk_is_charged();
  gsub_replacement_is_metered();
  float_keys_do_not_collide();
  metatable_chains_are_charged();
  sort_with_c_metamethods_is_charged();
  call_chains_are_bounded();
  long_numerals_are_not_numbers();
  long_string_compares_are_charged();
  sd_script_unload();
  TEST_EXIT("script_dos");
}
