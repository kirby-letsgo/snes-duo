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
            "time limit", 100);
  tick_case("balance",
            "local s function init() s = string.rep('(', 4 << 20) end "
            "function update() return { s:find('%b()') } end",
            "time limit", 100);
  tick_case("frontier",
            "local s, p function init() s = string.rep('a', 1 << 16) "
            "p = '%f[' .. string.rep('b', 4000) .. ']' end "
            "function update() return { s:find(p) } end",
            "time limit", 100);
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
  /* Weak values still work. */
  CHECK(fx_load("local wv = setmetatable({}, { __mode = 'v' }) "
                "function update() wv[1] = {} local x = {} for i = 1, 200000 "
                "do x[i % 100] = {} end "
                "return { gone = wv[1] == nil } end",
                SD_CART_NONE, NULL));
  const char *json = fx_tick(0);
  CHECK(json != NULL);
}

/* I1: turning the result into JSON is charged to the call's budget. */
static void json_walk_is_charged(void) {
  /* update() spends ~40% of the budget (2 instructions per iteration); the
   * 750k-entry walk would take it over. */
  tick_case("json walk",
            "init = function() local t = {} for i = 1, 150000 do t[i + 0.5] = "
            "true end "
            "big = { t, t, t, t, t } end "
            "function update() local n = 0 for i = 1, 200000 do n = n + i end "
            "return { x = big } end",
            "script exceeded", 250);
}

int main(void) {
  fx_reset(0, 0);
  pattern_steps_are_metered();
  integer_keys_do_not_collide();
  weak_keys_are_strong();
  json_walk_is_charged();
  sd_script_unload();
  TEST_EXIT("script_dos");
}
