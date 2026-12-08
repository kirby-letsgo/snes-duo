#include "pack_fixture.h"

int sd_test_failures = 0;

static void playing(void) {
  fx_reset(0, 0);
  pf_w8(0x7E0070, 5);
  pf_w8(0x7E0066, 0);
  pf_w8(0x7E13F2, 0x37);
  pf_w8(0x7E13F4, 13);
  pf_w8(0x7E13F6, 9);
  pf_w8(0x7E00B8, 0);
  pf_w8(0x7E007C, 4);
  pf_w8(0x7E0092, 1);
  pf_w8(0x7E0090, 2);
  pf_w8(0x7E008E, 4);
  pf_w8(0x7E13F0, 0x12);
  pf_w8(0x7E13F1, 0x04);
  pf_w8(0x7E1F40, 0x40);
  pf_w8(0x7E1F41, 0x12);
  pf_w8(0x7E0086, 0x0D);
}

int main(int argc, char **argv) {
  if (argc < 2) return 2;
  playing();
  CHECK(pf_load(argv[1], "super-castlevania-4", SD_CART_LOROM));
  const char *j = fx_tick(1);
  CHECK_PATH(j, "screen", "play");
  CHECK_PATH(j, "hp", "13");
  CHECK_PATH(j, "enemy", "9");
  CHECK_PATH(j, "hearts", "37");
  CHECK_PATH(j, "lives", "03");
  CHECK_PATH(j, "whipLevel", "2");
  CHECK_PATH(j, "whipName", "CHAIN");
  CHECK_PATH(j, "shot", "III ?");
  CHECK_PATH(j, "sub", "CROSS");
  CHECK_PATH(j, "subIcon", "atlas:icons#cross");
  CHECK_PATH(j, "time", "412");
  CHECK_PATH(j, "score", "000012400");
  CHECK_PATH(j, "stage", "3-2");
  CHECK_LEN(j, "ui", -1);

  /* Boss fight: switch to the boss page; raw HP shown. */
  pf_w8(0x7E00B8, 1);
  pf_w8(0x7E13E2, 0xFF);
  pf_w16(0x7E0586, 448);
  j = fx_tick(2);
  CHECK_PATH(j, "screen", "boss");
  CHECK_PATH(j, "ui.navigate", "boss");
  CHECK_PATH(j, "bossHp", "448");
  CHECK_PATH(j, "arena", "true");
  pf_w8(0x7E00B8, 0);
  j = fx_tick(3);
  CHECK_PATH(j, "ui.back", "true");

  /* No subweapon, past the swept stage table, paused. */
  pf_w8(0x7E008E, 0);
  pf_w8(0x7E0086, 0x31);
  pf_w8(0x7E0066, 1);
  j = fx_tick(4);
  CHECK_PATH(j, "sub", "NONE");
  CHECK_PATH(j, "subIcon", "");
  CHECK_PATH(j, "stage", "9+");
  CHECK_PATH(j, "screen", "paused");

  pf_w8(0x7E0070, 0);
  j = fx_tick(5);
  CHECK_PATH(j, "ready", "false");

  /* On the title the boss flag (noise) switches no page, rising or falling. */
  pf_w8(0x7E00B8, 1);
  CHECK_LEN(fx_tick(6), "ui", -1);
  pf_w8(0x7E00B8, 0);
  CHECK_LEN(fx_tick(7), "ui", -1);
  sd_script_unload();
  TEST_EXIT("pack_super_castlevania_4");
}
