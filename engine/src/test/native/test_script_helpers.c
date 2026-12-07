#include "script_fixture.h"

int sd_test_failures = 0;

int main(void) {
  fx_reset(0, 0);
  CHECK_JSON(
      fx_eval("bcd.byte(0x42), tostring(bcd.byte(0x4A)), tostring(bcd.byte(300))", SD_CART_NONE),
      "{\"r\":[42,\"nil\",\"nil\"]}");
  fx_wram[0x30] = 0x56;
  fx_wram[0x31] = 0x34;
  fx_wram[0x32] = 0x12;
  fx_wram[0x33] = 0xFA;
  CHECK_JSON(
      fx_eval(
          "bcd.read(0x7E0030, 3), bcd.read(0x7E0030, 3, 'be'), select(2, bcd.read(0x7E0031, 3)), "
          "select(2, bcd.read(0x002100, 1))",
          SD_CART_NONE),
      "{\"r\":[123456,563412,\"not BCD\",\"unmapped\"]}");

  CHECK_JSON(
      fx_eval("bits.test(5, 0), bits.test(5, 1), bits.field(0xABCD, 4, 8), bits.count(0xFF), "
              "bits.count(-1)",
              SD_CART_NONE),
      "{\"r\":[true,false,188,8,64]}");
  fx_wram[0x40] = 0x81;
  fx_wram[0x41] = 0x02;
  CHECK_JSON(fx_eval("bits.list(0x7E0040, 2), select(2, bits.list(0x002000, 1))", SD_CART_NONE),
             "{\"r\":[[0,7,9],\"unmapped\"]}");

  memcpy(&fx_wram[0x50], "HI  \0X", 6);
  CHECK_JSON(
      fx_eval(
          "text.ascii(0x7E0050, 6), text.decode('\\1\\2\\3\\0\\1', { [1] = 'A', [2] = 'B' }, 0), "
          "text.decode('\\1\\1', { [1] = 'ok' })",
          SD_CART_NONE),
      "{\"r\":[\"HI\",\"AB?\",\"okok\"]}");

  /* Addresses near the integer limits are unmapped, not overflowed. */
  CHECK_JSON(
      fx_eval("select(2, bcd.read(math.maxinteger, 2)), select(2, bits.list(math.maxinteger, 2)), "
              "select(2, text.ascii(math.maxinteger, 2)), select(2, bcd.read(-1, 1))",
              SD_CART_NONE),
      "{\"r\":[\"unmapped\",\"unmapped\",\"unmapped\",\"unmapped\"]}");
  CHECK(fx_eval("bits.field(1, 0, 33)", SD_CART_NONE) == NULL);
  CHECK(fx_eval("bits.test(1, 64)", SD_CART_NONE) == NULL);
  CHECK(fx_eval("text.ascii(0x7E0000, 257)", SD_CART_NONE) == NULL);

  CHECK(fx_load("function update() return { r = { tostring(edge('x', emu.frame() == 1)) } } end",
                SD_CART_NONE, NULL));
  CHECK_JSON(fx_tick(0), "{\"r\":[\"nil\"]}");
  CHECK_JSON(fx_tick(1), "{\"r\":[\"rose\"]}");
  CHECK_JSON(fx_tick(2), "{\"r\":[\"fell\"]}");
  CHECK_JSON(fx_tick(3), "{\"r\":[\"nil\"]}");
  sd_script_unload();
  TEST_EXIT("script_helpers");
}
