#include "pack_fixture.h"

int sd_test_failures = 0;

int main(void) {
  const char *j = "{\"a\":1, \"s\":\"x\\\"y\", \"o\":{\"b\":[10,{\"c\":true},[]]}, \"e\":{}}";
  CHECK_PATH(j, "a", "1");
  CHECK_PATH(j, "s", "x\\\"y");
  CHECK_PATH(j, "o.b[0]", "10");
  CHECK_PATH(j, "o.b[1].c", "true");
  CHECK_LEN(j, "o.b", 3);
  CHECK_LEN(j, "o.b[2]", 0);
  CHECK_LEN(j, "e", 0);
  CHECK_LEN(j, "nope", -1);
  char out[8];
  CHECK(!pf_json_get(j, "o.b[3]", out, sizeof(out)));
  CHECK(!pf_json_get(j, "o", out, 4)); /* too small */

  fx_reset(0, 0);
  pf_w24(0x7E0010, 0x123456);
  CHECK(fx_wram[0x10] == 0x56 && fx_wram[0x11] == 0x34 && fx_wram[0x12] == 0x12);
  pf_w16(0x7FFFFE, 0xBEEF);
  CHECK(fx_wram[0x1FFFE] == 0xEF && fx_wram[0x1FFFF] == 0xBE);
  pf_w8(0x700000, 1); /* not WRAM: reported as a failure */
  CHECK(sd_test_failures == 1);
  sd_test_failures = 0;
  TEST_EXIT("pack_fixture");
}
