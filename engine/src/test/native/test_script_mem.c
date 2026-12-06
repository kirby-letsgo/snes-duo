#include "script_fixture.h"

int sd_test_failures = 0;

int main(void) {
  fx_reset(0x2000, 0x800);
  fx_wram[0] = 0xAB;
  fx_wram[1] = 0xCD;
  fx_wram[2] = 0xEF;
  CHECK_JSON(fx_eval("mem.u8(0x7E0000), mem.u16(0x7E0000), mem.u24(0x7E0000), mem.s8(0x7E0000), "
                     "mem.s16(0x7E0000)",
                     SD_CART_NONE),
             "{\"r\":[171,52651,15715755,-85,-12885]}");
  CHECK_JSON(fx_eval("mem.u8(0x000000), mem.u8(0x800001)", SD_CART_NONE), "{\"r\":[171,205]}");
  CHECK_JSON(
      fx_eval("tostring(mem.u8(0x002100)), select(2, mem.u8(0x002100)), "
              "tostring(mem.u16(0x001FFF)), tostring(mem.u8(-1)), tostring(mem.u8(0x1000000))",
              SD_CART_NONE),
      "{\"r\":[\"nil\",\"unmapped\",\"nil\",\"nil\",\"nil\"]}");

  fx_wram[0x10] = 'a';
  fx_wram[0x11] = 'b';
  fx_wram[0x12] = 'c';
  CHECK_JSON(
      fx_eval("mem.bytes(0x7E0010, 3), #mem.bytes(0x7E0010, 0), tostring(mem.bytes(0x002000, 1))",
              SD_CART_NONE),
      "{\"r\":[\"abc\",0,\"nil\"]}");
  CHECK(fx_eval("mem.bytes(0x7E0000, 70000)", SD_CART_NONE) == NULL);
  CHECK_ERROR_HAS("0 to 65536");

  fx_cart[0] = 'A';
  fx_cart[1] = 'B';
  CHECK_JSON(fx_eval("mem.u8(0x700000), tostring(mem.u8(0x700000) and 'cart')", SD_CART_LOROM),
             "{\"r\":[65,\"cart\"]}");
  CHECK_JSON(fx_eval("tostring(mem.u8(0x700000))", SD_CART_NONE), "{\"r\":[\"nil\"]}");
  CHECK_JSON(fx_eval("mem.sram(0, 2), tostring(mem.sram(0x1FFF, 2)), select(2, mem.sram(-1, 1))",
                     SD_CART_NONE),
             "{\"r\":[\"AB\",\"nil\",\"out of range\"]}");

  CHECK_JSON(fx_eval("tostring(mem.u8(math.maxinteger)), tostring(mem.u8(math.mininteger)), "
                     "tostring(mem.bytes(math.maxinteger, 1)), tostring(mem.u24(0xFFFFFE))",
                     SD_CART_NONE),
             "{\"r\":[\"nil\",\"nil\",\"nil\",\"nil\"]}");
  CHECK(fx_eval("mem.u8('x')", SD_CART_NONE) == NULL); /* not an address */

  fx_iram[0x30] = 5;
  CHECK_JSON(fx_eval("mem.u8(0x003030)", SD_CART_SA1), "{\"r\":[5]}");
  fx_reset(0, 0);
  CHECK_JSON(fx_eval("tostring(mem.sram(0, 1))", SD_CART_NONE), "{\"r\":[\"nil\"]}");
  sd_script_unload();
  TEST_EXIT("script_mem");
}
