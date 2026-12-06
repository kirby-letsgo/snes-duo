#include <lua.h>
#include <stdlib.h>

#include "script_fixture.h"

int sd_test_failures = 0;

static void push_saved(lua_State *L, void *ud) {
  (void)ud;
  lua_createtable(L, 0, 3);
  lua_pushinteger(L, 7);
  lua_setfield(L, -2, "best");
  lua_pushinteger(L, 1);
  lua_setfield(L, -2, "bad key");
  lua_newtable(L);
  lua_setfield(L, -2, "table");
}

/* Over 8 KiB as JSON: dropped as a whole. */
static void push_oversized(lua_State *L, void *ud) {
  (void)ud;
  char big[1001];
  memset(big, 'q', 1000);
  big[1000] = '\0';
  lua_createtable(L, 0, 9);
  for (int i = 0; i < 9; i++) {
    lua_pushstring(L, big);
    char key[8];
    snprintf(key, sizeof(key), "k%d", i);
    lua_setfield(L, -2, key);
  }
}

static void take_is(const char *expected) {
  char *json = sd_script_store_take();
  if (expected) {
    CHECK_JSON(json, expected);
  } else {
    CHECK(json == NULL);
  }
  free(json);
}

int main(void) {
  fx_reset(0, 0);
  CHECK(fx_load(
      "function update() local ok = store.set('best', 42) return { r = { ok, store.get('best') } } "
      "end "
      "actions = {} "
      "function actions.del() store.set('best', nil) end "
      "function actions.bad() return { r = { select(2, store.set('bad key', 1)), "
      "  select(2, store.set('s', string.rep('x', 1025))), select(2, store.set('t', {})), "
      "  select(2, store.set('n', 0/0)) } } end "
      "function actions.fill() local last for i = 1, 70 do local ok, why = store.set('k' .. i, i) "
      "  if not ok then last = why break end end return { r = { last } } end "
      "function actions.big() local last for i = 1, 9 do local ok, why = "
      "  store.set('b' .. i, string.rep('z', 1000)) if not ok then last = why break end end "
      "  return { r = { last } } end",
      SD_CART_NONE, NULL));
  take_is(NULL);
  CHECK_JSON(fx_tick(0), "{\"r\":[true,42]}");
  take_is("{\"best\":42}");
  CHECK_JSON(fx_tick(1), "{\"r\":[true,42]}");
  take_is(NULL); /* same value: no change */

  CHECK(fx_action("del", NULL) == NULL);
  take_is("{}");

  CHECK_JSON(
      fx_action("bad", NULL),
      "{\"r\":[\"store keys are 1-64 letters, digits, '_', '-' or '.'\",\"strings are at most 1024 "
      "bytes\",\"store values are strings, numbers, booleans or nil\",\"numbers must be "
      "finite\"]}");
  CHECK_JSON(fx_action("fill", NULL), "{\"r\":[\"at most 64 store keys\"]}");

  CHECK(
      fx_load("actions = {} function actions.big() local last for i = 1, 9 do local ok, why = "
              "store.set('b' .. i, string.rep('z', 1000)) if not ok then last = why break end end "
              "return { r = { last } } end "
              "function update() return { r = { store.get('best') or 'none', "
              "tostring(store.get('bad key')) } } end",
              SD_CART_NONE, NULL));
  CHECK_JSON(fx_tick(0), "{\"r\":[\"none\",\"nil\"]}"); /* a new state starts empty */
  CHECK(sd_script_store_load(push_saved, NULL));
  CHECK_JSON(fx_tick(1), "{\"r\":[7,\"nil\"]}");
  take_is(NULL); /* loading isn't a change */
  CHECK_JSON(fx_action("big", NULL), "{\"r\":[\"the store is full (8 KiB)\"]}");
  CHECK(sd_script_store_load(push_oversized, NULL));
  CHECK_JSON(fx_tick(2), "{\"r\":[\"none\",\"nil\"]}");

  /* Stored strings that aren't UTF-8 still come out as valid JSON. */
  CHECK(
      fx_load("function update() store.set('raw', '\\255a\\0') return {} end", SD_CART_NONE, NULL));
  CHECK_JSON(fx_tick(0), "{}");
  take_is("{\"raw\":\"\\ufffda\\u0000\"}");
  sd_script_unload();
  TEST_EXIT("script_store");
}
