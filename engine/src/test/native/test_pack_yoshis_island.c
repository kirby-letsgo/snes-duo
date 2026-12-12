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

/* update() at [frame] after the game's frame counter ($7E0030) moved, as it does every frame. */
static const char *tick(int64_t frame) {
  fx_wram[0x30]++;
  return fx_tick(frame);
}

int main(int argc, char **argv) {
  if (argc < 2) return 2;
  in_level();
  CHECK(pf_load(argv[1], "yoshis-island", SD_CART_SUPERFX));
  /* The first tick can't tell yet whether the frame counter runs: waiting card. */
  const char *j = tick(0);
  CHECK_PATH(j, "ready", "false");
  j = tick(1);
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
  j = tick(2);
  CHECK_PATH(j, "babyLost", "true");

  /* World map: level-only GSU fields are not read. */
  pf_w8(0x7E0118, 0x22);
  j = tick(3);
  CHECK_PATH(j, "screen", "map");
  CHECK_PATH(j, "eggs", "0");
  CHECK_PATH(j, "babyLost", "false");

  pf_w8(0x7E0118, 0x3F);
  j = tick(4);
  CHECK_PATH(j, "screen", "gameover");
  CHECK_PATH(j, "state", "Game over");

  pf_w8(0x7E0118, 0x02);
  j = tick(5);
  CHECK_PATH(j, "ready", "false");

  /* A best-score byte above 100 (bits 0-6 are unverified) is shown as 100. */
  pf_w8(0x7E0118, 0x22);
  pf_w8(0x7E02B9, 0x7F);
  j = tick(6);
  CHECK_PATH(j, "scores[1].score", "100");

  /* The documented intro stage values still count as a game. */
  pf_w16(0x7E021A, 0x80);
  CHECK_PATH(tick(7), "ready", "true");
  pf_w16(0x7E021A, 0x0B);
  j = tick(8);
  CHECK_PATH(j, "ready", "true");
  CHECK_PATH(j, "stage", "1-1"); /* 1-1 entered from the intro */
  pf_w16(0x7E021A, 0x80);
  CHECK_PATH(tick(8), "stage", "World 1");

  /* In-game modes outside the level never show the file prompt: world end and credits, bonus
   * games, mini-battles, boss score and the middle-ring restart. Title modes still do. */
  static const struct {
    unsigned mode;
    const char *screen;
  } MODES[] = {{0x16, "cutscene"}, {0x1D, "cutscene"}, {0x1E, "map"},     {0x1F, "map"},
               {0x29, "bonus"},    {0x2C, "bonus"},    {0x2D, "battle"},  {0x30, "battle"},
               {0x31, "goal"},     {0x33, "goal"},     {0x34, "loading"}, {0x36, "loading"},
               {0x00, "title"},    {0x0A, "title"},    {0x37, "title"},   {0x39, "title"}};
  for (size_t i = 0; i < sizeof(MODES) / sizeof(MODES[0]); i++) {
    pf_w8(0x7E0118, MODES[i].mode);
    j = tick(8);
    CHECK_PATH(j, "screen", MODES[i].screen);
    CHECK_PATH(j, "ready", MODES[i].mode <= 0x0A || MODES[i].mode >= 0x37 ? "false" : "true");
  }

  /* Power-on noise (seen in the ROM smoke run): a level mode, but any one implausible byte keeps
   * the waiting card up. */
  static const struct {
    uint32_t addr;
    unsigned value;
    int width;
  } NOISE[] = {{0x7E0218, 0x03, 2},
               {0x7E0218, 0x0C, 2},
               {0x7E021A, 0x0A, 2},
               {0x7E0379, 1000, 2},
               {0x7E0B0F, 0x01, 1}};
  for (size_t i = 0; i < sizeof(NOISE) / sizeof(NOISE[0]); i++) {
    in_level();
    if (NOISE[i].width == 2) {
      pf_w16(NOISE[i].addr, NOISE[i].value);
    } else {
      pf_w8(NOISE[i].addr, NOISE[i].value);
    }
    j = tick(9 + (int64_t)i);
    CHECK_PATH(j, "ready", "false");
    CHECK_LEN(j, "ui", -1);
  }

  /* Boot: plausible cleared memory and a goal mode, but the frame counter holds still (the game's
   * main loop hasn't started). Waiting card until it moves. */
  CHECK(pf_load(argv[1], "yoshis-island", SD_CART_SUPERFX));
  in_level();
  pf_w8(0x7E0118, 0x25);
  CHECK_PATH(fx_tick(20), "ready", "false");
  j = fx_tick(21);
  CHECK_PATH(j, "ready", "false");
  CHECK_LEN(j, "ui", -1);
  j = tick(22);
  CHECK_PATH(j, "ready", "true");
  CHECK_PATH(j, "screen", "goal");
  sd_script_unload();
  TEST_EXIT("pack_yoshis_island");
}
