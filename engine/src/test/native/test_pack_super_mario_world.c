#include "pack_fixture.h"

int sd_test_failures = 0;

static void in_level(void) {
  fx_reset(0x800, 0);
  pf_w8(0x7E0100, 0x14);
  pf_w8(0x7E0DBE, 4);
  pf_w8(0x7E0DBF, 43);
  pf_w24(0x7E0F34, 1245);
  pf_w8(0x7E0F48, 27);
  pf_w8(0x7E0019, 3);
  pf_w8(0x7E0DC2, 1);
  pf_w8(0x7E0F31, 2);
  pf_w8(0x7E0F32, 8);
  pf_w8(0x7E0F33, 7);
  pf_w8(0x7E13BF, 0x2A);
  pf_w8(0x7E1F11, 1);
  pf_w8(0x7E1420, 3);
  pf_w8(0x7E1F2E, 2);
  pf_w8(0x7E1EA2 + 0x29, 0x89);
  pf_w8(0x7E1F28, 1);
  pf_w8(0x7E187A, 1);
  pf_w8(0x7E14AD, 88);
}

int main(int argc, char **argv) {
  if (argc < 2) return 2;
  in_level();
  CHECK(pf_load(argv[1], "super-mario-world", SD_CART_LOROM));
  const char *j = fx_tick(1);
  CHECK_PATH(j, "screen", "level");
  CHECK_PATH(j, "ui.navigate", "level");
  CHECK_PATH(j, "lives", "5");
  CHECK_PATH(j, "coins", "43");
  CHECK_PATH(j, "score", "12450");
  CHECK_PATH(j, "bonus", "27");
  CHECK_PATH(j, "power", "FIRE");
  CHECK_PATH(j, "reserveIcon", "atlas:icons#mushroom");
  CHECK_PATH(j, "time", "287");
  CHECK_PATH(j, "timeLow", "false");
  CHECK_PATH(j, "levelName", "YOSHI'S ISLAND 2");
  CHECK_PATH(j, "world", "YOSHI'S ISLAND");
  CHECK_PATH(j, "dragon", "3");
  CHECK_PATH(j, "dragonText", "3/5");
  CHECK_PATH(j, "allFiveBefore", "false");
  CHECK_PATH(j, "inLevel", "true");
  CHECK_PATH(j, "yoshi", "RIDING");
  CHECK_PATH(j, "pswitch", "88");
  CHECK_PATH(j, "exits", "2");
  CHECK_PATH(j, "beaten", "1");
  CHECK_PATH(j, "palaces[0].name", "YELLOW");
  CHECK_PATH(j, "palaces[0].on", "true");
  CHECK_PATH(j, "palaces[1].on", "false");

  /* The "all 5 before" flag: translevel $2A is byte $1F2F + 5, bit 0x80 >> 2 = 0x20. Neighbouring
   * bits (levels $29 and $2B) must not count. */
  pf_w8(0x7E1F2F + 5, 0x40 | 0x10);
  CHECK_PATH(fx_tick(10), "allFiveBefore", "false");
  pf_w8(0x7E1F2F + 5, 0x20);
  CHECK_PATH(fx_tick(11), "allFiveBefore", "true");
  pf_w8(0x7E1F2F + 5, 0);

  /* Low time warns; an unknown level shows its id. */
  pf_w8(0x7E0F31, 0);
  pf_w8(0x7E0F32, 9);
  pf_w8(0x7E13BF, 0x31);
  pf_w8(0x7E0DC2, 0);
  j = fx_tick(2);
  CHECK_PATH(j, "time", "97");
  CHECK_PATH(j, "timeLow", "true");
  CHECK_PATH(j, "levelName", "LEVEL 49"); /* decimal, never hex */
  CHECK_PATH(j, "reserveIcon", "");
  CHECK_PATH(j, "player", "MARIO");
  pf_w8(0x7E13BF, 0x15);
  CHECK_PATH(fx_tick(2), "levelName", "DONUT PLAINS 1");

  /* Luigi's turn: his own submap, score and bonus stars, and his name on the lives box. */
  pf_w8(0x7E0DB3, 1);
  pf_w8(0x7E1F12, 3);
  pf_w24(0x7E0F37, 77);
  pf_w8(0x7E0F49, 12);
  j = fx_tick(2);
  CHECK_PATH(j, "player", "LUIGI");
  CHECK_PATH(j, "world", "FOREST OF ILLUSION");
  CHECK_PATH(j, "score", "770");
  CHECK_PATH(j, "bonus", "12");
  pf_w8(0x7E0DB3, 0);

  /* Back on the map: the world page. */
  pf_w8(0x7E0100, 0x0E);
  j = fx_tick(3);
  CHECK_PATH(j, "screen", "overworld");
  CHECK_PATH(j, "ui.navigate", "world");
  CHECK_PATH(j, "inLevel",
             "false"); /* time, dragon coins and timers hold stale values on the map */

  pf_w8(0x7E0100, 0x02);
  j = fx_tick(4);
  CHECK_PATH(j, "ready", "false");

  /* Power-on noise (seen in the ROM smoke run): each implausible byte alone keeps the waiting
   * card up, even with the level mode set, and never switches pages. */
  pf_w8(0x7E0100, 0x14);
  pf_w8(0x7E0F31, 0);
  pf_w8(0x7E0F32, 0);
  pf_w8(0x7E0F33, 0);
  pf_w8(0x7E0DBE, 4);
  CHECK_PATH(fx_tick(5), "ready", "true"); /* the baseline is a plausible level */
  pf_w8(0x7E0100, 0x0D);
  CHECK_PATH(fx_tick(6), "ready", "true");
  static const struct {
    uint32_t addr;
    unsigned value;
  } NOISE[] = {{0x7E0100, 0x8A}, {0x7E0DBE, 99}, {0x7E0DC2, 5}, {0x7E0F32, 0x0A}};
  for (size_t i = 0; i < sizeof(NOISE) / sizeof(NOISE[0]); i++) {
    CHECK(pf_load(argv[1], "super-mario-world", SD_CART_LOROM));
    pf_w8(0x7E0100, 0x14);
    unsigned saved = fx_wram[NOISE[i].addr - 0x7E0000u];
    pf_w8(NOISE[i].addr, NOISE[i].value);
    j = fx_tick(7);
    CHECK_PATH(j, "ready", "false");
    CHECK_LEN(j, "ui", -1);
    pf_w8(NOISE[i].addr, saved);
  }
  sd_script_unload();
  TEST_EXIT("pack_super_mario_world");
}
