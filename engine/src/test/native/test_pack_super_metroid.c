#include "pack_fixture.h"

#include <string.h>

int sd_test_failures = 0;

static void playing(void) {
  fx_reset(0x2000, 0);
  pf_w16(0x7E0998, 0x08);
  pf_w16(0x7E09C2, 373);
  pf_w16(0x7E09C4, 699);
  pf_w16(0x7E09C6, 34);
  pf_w16(0x7E09C8, 45);
  pf_w16(0x7E09CA, 5);
  pf_w16(0x7E09CC, 10);
  pf_w16(0x7E09CE, 3);
  pf_w16(0x7E09D0, 5);
  pf_w16(0x7E09C0, 1);
  pf_w16(0x7E09D4, 100);
  pf_w16(0x7E09D6, 40);
  pf_w16(0x7E09A2, 0x1105); /* varia, morph, hi-jump, bombs */
  pf_w16(0x7E09A4, 0x1125); /* + gravity collected */
  pf_w16(0x7E09A6, 0x1001); /* charge + wave */
  pf_w16(0x7E09A8, 0x1007); /* + ice, spazer */
  pf_w16(0x7E079F, 1);
  pf_w16(0x7E07A1, 0x17);
  pf_w16(0x7E07A3, 0);
  pf_w16(0x7E0AF6, 0x0400);
  pf_w16(0x7E0AFA, 0x0100);
  pf_w8(0x7E07F7 + 1 * 4 + 3, 0x10); /* row 1, column 27 explored */
  pf_w16(0x7E09E0, 1);
  pf_w16(0x7E09DE, 42);
  pf_w16(0x7E09DC, 5);
  pf_w8(0x7ED870, 0x07);
}

int main(int argc, char **argv) {
  if (argc < 2) return 2;
  playing();
  CHECK(pf_load(argv[1], "super-metroid", SD_CART_LOROM));
  const char *j = fx_tick(1);
  CHECK_PATH(j, "screen", "play");
  CHECK_PATH(j, "energyShown", "73");
  CHECK_PATH(j, "tanksFull", "3");
  CHECK_PATH(j, "tanksTotal", "6");
  CHECK_PATH(j, "reserve", "40/100 AUTO");
  CHECK_PATH(j, "time", "01:42:05");
  CHECK_PATH(j, "ammo[0].label", "MISSILE");
  CHECK_PATH(j, "ammo[0].value", "034");
  CHECK_PATH(j, "ammo[0].max", "45");
  CHECK_PATH(j, "ammo[2].value", "03");
  CHECK_PATH(j, "beams[0].name", "CHARGE");
  CHECK_PATH(j, "beams[0].on", "true");
  CHECK_PATH(j, "beams[1].name", "ICE");
  CHECK_PATH(j, "beams[1].have", "true");
  CHECK_PATH(j, "beams[1].on", "false");
  CHECK_PATH(j, "beams[4].have", "false");
  CHECK_PATH(j, "gear[1].name", "GRAVITY");
  CHECK_PATH(j, "gear[1].have", "true");
  CHECK_PATH(j, "gear[1].on", "false");
  CHECK_LEN(j, "gear", 11);
  CHECK_LEN(j, "gearShort", 6);
  CHECK_PATH(j, "gearShort[5].name", "SPEED");
  CHECK_PATH(j, "itemsFound", "3");
  CHECK_PATH(j, "area", "BRINSTAR ?");

  static char map[4096];
  CHECK(pf_json_get(j, "map", map, sizeof(map)));
  CHECK(strlen(map) == 64 * 32);
  CHECK(map[1 * 64 + 27] == '1');
  CHECK(map[2 * 64 + 27] == '2'); /* Samus: column 0x17 + 4, row 0 + 1 + 1 */
  CHECK(map[0] == '0');

  /* The same memory gives the same map string (it is cached between ticks). */
  CHECK_PATH(fx_tick(2), "area", "BRINSTAR ?");

  /* Pausing follows the game's pause screen: the fade (0C) does nothing yet; the pause screen opens
   * on the map ($0727 = 0); R switches to equipment ($0727 = 1); unpausing returns to the page
   * shown before. */
  pf_w16(0x7E0998, 0x0C);
  j = fx_tick(3);
  CHECK_PATH(j, "screen", "paused");
  CHECK_LEN(j, "ui", -1);
  pf_w16(0x7E0998, 0x0F);
  pf_w16(0x7E0727, 0);
  j = fx_tick(4);
  CHECK_PATH(j, "ui.navigate", "map");
  pf_w16(0x7E0727, 1);
  j = fx_tick(5);
  CHECK_PATH(j, "ui.navigate", "items");
  j = fx_tick(6);
  CHECK_LEN(j, "ui", -1);
  pf_w16(0x7E0998, 0x08);
  j = fx_tick(7);
  CHECK_PATH(j, "ui.navigate", "status");

  /* The demo writes fake equipment: show the waiting card instead. */
  pf_w16(0x7E0998, 0x2A);
  j = fx_tick(8);
  CHECK_PATH(j, "screen", "demo");
  CHECK_PATH(j, "ready", "false");

  /* Not playing: the pause page switches never happen. */
  pf_w16(0x7E0998, 0x01);
  CHECK_LEN(fx_tick(9), "ui", -1);
  pf_w16(0x7E0998, 0x0F); /* paused while play ... */
  CHECK_PATH(fx_tick(10), "ui.navigate", "items");
  pf_w16(0x7E0998, 0x01); /* ... then straight to the title: no "back" from a waiting card */
  j = fx_tick(11);
  CHECK_PATH(j, "ready", "false");
  CHECK_LEN(j, "ui", -1);

  /* Back in play: manual reserve (unverified) carries a "?", and moving Samus one cell right
   * rebuilds the cached map. */
  pf_w16(0x7E0998, 0x08);
  pf_w16(0x7E09C0, 2);
  pf_w16(0x7E0AF6, 0x0500);
  j = fx_tick(12);
  CHECK_PATH(j, "reserve", "40/100 MANUAL ?");
  CHECK(pf_json_get(j, "map", map, sizeof(map)));
  CHECK(map[2 * 64 + 28] == '2' && map[2 * 64 + 27] != '2');
  pf_w16(0x7E0AF6, 0x0400);
  CHECK(pf_json_get(fx_tick(13), "map", map, sizeof(map)));
  CHECK(map[2 * 64 + 27] == '2' && map[2 * 64 + 28] != '2');

  /* Power-on noise (seen in the ROM smoke run): the pause state with any one impossible value is
   * no game, and switches no page. */
  static const struct {
    uint32_t addr;
    unsigned value;
  } NOISE[] = {{0x7E09C4, 98},   {0x7E09C4, 1599}, {0x7E09C4, 650}, {0x7E09C2, 700}, {0x7E09C6, 46},
               {0x7E09CC, 1000}, {0x7E079F, 8},    {0x7E09DE, 60},  {0x7E09DC, 60}};
  for (size_t i = 0; i < sizeof(NOISE) / sizeof(NOISE[0]); i++) {
    playing();
    CHECK(pf_load(argv[1], "super-metroid", SD_CART_LOROM));
    pf_w16(0x7E0998, 0x0F);
    pf_w16(NOISE[i].addr, NOISE[i].value);
    j = fx_tick(14);
    CHECK_PATH(j, "ready", "false");
    CHECK_LEN(j, "ui", -1);
  }
  sd_script_unload();
  TEST_EXIT("pack_super_metroid");
}
