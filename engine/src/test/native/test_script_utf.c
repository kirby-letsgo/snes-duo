/* Java strings reach Lua as standard UTF-8 (sd_utf16_to_utf8, used by jni_script.c), and come back
 * through JSON intact: a 4-byte character as a surrogate-pair escape. */
#include <lua.h>
#include <stdlib.h>

#include "script_fixture.h"
#include "sd_utf.h"

int sd_test_failures = 0;

static size_t encode(const uint16_t *in, size_t n, char *out) {
  return sd_utf16_to_utf8(in, n, out);
}

static void encoder_cases(void) {
  char out[64];
  const uint16_t ascii[] = {'h', 'i', 0, '!'};
  CHECK(encode(ascii, 4, out) == 4 && memcmp(out, "hi\0!", 4) == 0); /* NUL is one zero byte */
  const uint16_t two_three[] = {0xE9, 0x20AC};                       /* é € */
  CHECK(encode(two_three, 2, out) == 5 && memcmp(out, "\xC3\xA9\xE2\x82\xAC", 5) == 0);
  const uint16_t mushroom[] = {0xD83C, 0xDF44}; /* U+1F344 */
  CHECK(encode(mushroom, 2, out) == 4 && memcmp(out, "\xF0\x9F\x8D\x84", 4) == 0);
  const uint16_t lone[] = {0xD83C, 'a', 0xDF44, 0xDBFF}; /* unpaired surrogates -> U+FFFD */
  CHECK(encode(lone, 4, out) == 10 && memcmp(out,
                                             "\xEF\xBF\xBD"
                                             "a"
                                             "\xEF\xBF\xBD\xEF\xBF\xBD",
                                             10) == 0);
  const uint16_t reversed[] = {0xDF44, 0xD83C};
  CHECK(encode(reversed, 2, out) == 6);
  const uint16_t max[] = {0xDBFF, 0xDFFF, 0xFFFF}; /* U+10FFFF, U+FFFF */
  CHECK(encode(max, 3, out) == 7 && memcmp(out, "\xF4\x8F\xBF\xBF\xEF\xBF\xBF", 7) == 0);
  CHECK(encode(NULL, 0, out) == 0);
}

static const uint16_t LABEL[] = {0xD83C, 0xDF44, 0xE9}; /* 🍄é */

static void push_label(lua_State *L, void *ud) {
  (void)ud;
  char buf[SD_UTF8_MAX_BYTES(3)];
  size_t n = sd_utf16_to_utf8(LABEL, 3, buf);
  lua_createtable(L, 0, 1);
  lua_pushlstring(L, buf, n);
  lua_setfield(L, -2, "label");
}

static void round_trips(void) {
  CHECK(fx_load("function update(ui) return { ui.label, utf8.len(ui.label) } end "
                "actions = {} function actions.save() store.set('m', ui.label .. '!') end",
                SD_CART_NONE, NULL));
  CHECK(sd_script_set_ui(push_label, NULL));
  CHECK_JSON(fx_tick(0), "[\"\\ud83c\\udf44\xC3\xA9\",2]");
  CHECK(fx_action("save", NULL) == NULL);
  char *json = sd_script_store_take();
  CHECK_JSON(json, "{\"m\":\"\\ud83c\\udf44\xC3\xA9!\"}");
  free(json);
  CHECK(sd_script_store_load(push_label, NULL)); /* "label" -> 🍄é */
  CHECK(fx_load("function update() return { s = store.get('label') } end", SD_CART_NONE, NULL));
  CHECK(sd_script_store_load(push_label, NULL));
  CHECK_JSON(fx_tick(1), "{\"s\":\"\\ud83c\\udf44\xC3\xA9\"}");
}

int main(void) {
  fx_reset(0, 0);
  encoder_cases();
  round_trips();
  sd_script_unload();
  TEST_EXIT("script_utf");
}
