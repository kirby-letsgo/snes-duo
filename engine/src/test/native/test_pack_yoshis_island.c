#include "pack_fixture.h"

int sd_test_failures = 0;

static void gsu16(unsigned offset, unsigned value) {
  fx_cart[offset] = (uint8_t)(value & 0xFFu);
  fx_cart[offset + 1] = (uint8_t)(value >> 8);
}

static void in_level(void) {
  fx_reset(0x2000, 0);
  pf_w8(0x7E0118, 0x0F);
  pf_w16(0x7E0218, 0);
  pf_w16(0x7E021A, 2);
  pf_w16(0x7E0379, 3);
  pf_w16(0x7E037B, 41);
  pf_w16(0x7E03B4, 13);
  pf_w16(0x7E03B8, 4);
  pf_w16(0x7E03B6, 240);
  pf_w16(0x7E03A9, 4200);
  pf_w8(0x7E0357, 3);
  pf_w8(0x7E0358, 3);
  pf_w8(0x7E0359, 7);
  pf_w8(0x7E02B8, 0xE4); /* 1-1 cleared with 100 */
  gsu16(0x1DF6, 8);      /* 4 eggs */
  gsu16(0x01B2, 0x8000); /* Baby Mario riding */
}

int main(int argc, char **argv) {
  if (argc < 2) return 2;
  in_level();
  CHECK(pf_load(argv[1], "yoshis-island", SD_CART_SUPERFX));
  const char *j = fx_tick(1);
  CHECK_PATH(j, "screen", "level");
  CHECK_PATH(j, "stage", "1-3");
  CHECK_PATH(j, "stars", "24");
  CHECK_PATH(j, "red", "13");
  CHECK_PATH(j, "flowers", "4");
  CHECK_PATH(j, "score", "77");
  CHECK_PATH(j, "scoreText", "24 + 13 + 40 =");
  CHECK_PATH(j, "toGo", "23 more for 100!");
  CHECK_PATH(j, "eggs", "4");
  CHECK_PATH(j, "babyLost", "false");
  CHECK_PATH(j, "lives", "3");
  CHECK_PATH(j, "coins", "41");
  CHECK_PATH(j, "time", "1:10");
  CHECK_LEN(j, "items", 2);
  CHECK_PATH(j, "items[0].name", "POW");
  CHECK_PATH(j, "items[0].count", "2");
  CHECK_PATH(j, "items[1].name", "GREEN MELON");
  CHECK_LEN(j, "scores", 8);
  CHECK_PATH(j, "scores[0].label", "1-1");
  CHECK_PATH(j, "scores[0].score", "100");
  CHECK_PATH(j, "scores[0].cleared", "true");
  CHECK_PATH(j, "scores[1].cleared", "false");

  /* Baby Mario knocked off: the alert shows. */
  gsu16(0x01B2, 0x0000);
  j = fx_tick(2);
  CHECK_PATH(j, "babyLost", "true");

  /* World map: level-only GSU fields are not read. */
  pf_w8(0x7E0118, 0x22);
  j = fx_tick(3);
  CHECK_PATH(j, "screen", "map");
  CHECK_PATH(j, "eggs", "0");
  CHECK_PATH(j, "babyLost", "false");

  pf_w8(0x7E0118, 0x3F);
  j = fx_tick(5);
  CHECK_PATH(j, "screen", "gameover");
  CHECK_PATH(j, "state", "Game over");

  pf_w8(0x7E0118, 0x02);
  j = fx_tick(4);
  CHECK_PATH(j, "ready", "false");
  sd_script_unload();
  TEST_EXIT("pack_yoshis_island");
}
