#include "script_fixture.h"

int sd_test_failures = 0;

static const char *ACTIONS =
    "function update() local ok, why = mem.write8(0x7E0000, 1) return { r = { ok, why } } end "
    "actions = {} "
    "function actions.w8() return { r = { mem.write8(0x7E0000, 0x5A) } } end "
    "function actions.w16() return { r = { mem.write16(0x000010, 0x1234) } } end "
    "function actions.wb() return { r = { mem.writeBytes(0x7E0020, '\\1\\2\\3') } } end "
    "function actions.cart() return { r = { mem.write8(0x700000, 1) } } end "
    "function actions.big() return { r = { mem.writeBytes(0x7E0000, string.rep('x', 65)) } } end "
    "function actions.empty() return { r = { mem.writeBytes(0x7E0000, '') } } end "
    "function actions.cross() return { r = { mem.writeBytes(0x001FFF, '\\9\\9') } } end "
    "function actions.many() local out = {} for i = 1, 5 do "
    "  local ok, why = mem.writeBytes(0x7E0100 + i * 64, string.rep('y', 64)) out[i] = why or ok "
    "end "
    "  return { r = out } end "
    "function actions.huge() return { r = { mem.write8(math.maxinteger, 1), mem.write8(-1, 1) } } "
    "end "
    "function actions.io() return { r = { mem.write8(0x002100, 1) } } end "
    "function actions.range() return { mem.write8(0x7E0030, 256), mem.write16(0x7E0030, 65536), "
    "  mem.write8(0x7E0030, -129), mem.write8(0x7E0031, -1), mem.write16(0x7E0032, -2) } end "
    "function actions.keep() saved = function() return mem.write8(0x7E0000, 7) end end "
    "function actions.later() return { r = { saved() } } end ";

int main(void) {
  fx_reset(0x2000, 0);
  CHECK(fx_load("ok0, why0 = nil, nil function init() ok0, why0 = mem.write8(0x7E0000, 1) end "
                "function update() return { r = { ok0, why0 } } end",
                SD_CART_LOROM, NULL));
  CHECK_JSON(fx_tick(0), "{\"r\":[false,\"writes only work inside an action (a tap)\"]}");
  CHECK(fx_wram[0] == 0);

  CHECK(fx_load(ACTIONS, SD_CART_LOROM, NULL));
  CHECK_JSON(fx_tick(0), "{\"r\":[false,\"writes only work inside an action (a tap)\"]}");
  CHECK(fx_wram[0] == 0);

  CHECK_JSON(fx_action("w8", NULL), "{\"r\":[true]}");
  CHECK(fx_wram[0] == 0x5A);
  CHECK_JSON(fx_action("w16", NULL), "{\"r\":[true]}");
  CHECK(fx_wram[0x10] == 0x34 && fx_wram[0x11] == 0x12);
  CHECK_JSON(fx_action("wb", NULL), "{\"r\":[true]}");
  CHECK(fx_wram[0x20] == 1 && fx_wram[0x21] == 2 && fx_wram[0x22] == 3);

  CHECK_JSON(fx_action("w8", "Packs can't change games (Settings)"),
             "{\"r\":[false,\"Packs can't change games (Settings)\"]}");
  CHECK_JSON(fx_action("cart", NULL), "{\"r\":[false,\"only work RAM (WRAM) can be written\"]}");
  CHECK(fx_cart[0] == 0);
  CHECK_JSON(fx_action("big", NULL), "{\"r\":[false,\"a write must be 1 to 64 bytes\"]}");
  CHECK_JSON(fx_action("empty", NULL), "{\"r\":[false,\"a write must be 1 to 64 bytes\"]}");
  CHECK_JSON(fx_action("cross", NULL), "{\"r\":[false,\"only work RAM (WRAM) can be written\"]}");
  CHECK(fx_wram[0x1FFF] == 0);
  CHECK_JSON(fx_action("huge", NULL),
             "{\"r\":[false,false,\"only work RAM (WRAM) can be written\"]}");
  /* M8: values out of range are refused, not truncated; signed values are accepted. */
  CHECK_JSON(fx_action("range", NULL), "[false,false,false,true,true]");
  CHECK(fx_wram[0x30] == 0 && fx_wram[0x31] == 0xFF && fx_wram[0x32] == 0xFE &&
        fx_wram[0x33] == 0xFF);
  CHECK_JSON(fx_action("io", NULL), "{\"r\":[false,\"only work RAM (WRAM) can be written\"]}");
  CHECK_JSON(fx_action("many", NULL),
             "{\"r\":[true,true,true,true,\"at most 256 bytes per action\"]}");
  CHECK_JSON(fx_action("many", NULL),
             "{\"r\":[true,true,true,true,\"at most 256 bytes per action\"]}");

  CHECK(fx_action("keep", NULL) == NULL);
  CHECK_JSON(fx_action("later", "denied"), "{\"r\":[false,\"denied\"]}");
  CHECK(fx_load(ACTIONS, SD_CART_LOROM, NULL));
  CHECK(fx_action("keep", NULL) == NULL);
  CHECK(fx_load("function update() return { r = { saved and saved() } } end", SD_CART_LOROM, NULL));
  CHECK_JSON(fx_tick(0), "{\"r\":{}}"); /* new state: no saved closure */
  sd_script_unload();
  TEST_EXIT("script_write");
}
