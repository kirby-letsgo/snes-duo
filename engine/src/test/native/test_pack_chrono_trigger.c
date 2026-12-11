#include "pack_fixture.h"

int sd_test_failures = 0;

static void name_at(uint32_t bus, const char *ascii) {
  for (; *ascii; ascii++, bus++) {
    char c = *ascii;
    unsigned b = c >= 'a' ? 0xBAu + (unsigned)(c - 'a') : 0xA0u + (unsigned)(c - 'A');
    pf_w8(bus, b);
  }
  pf_w8(bus, 0x00);
}

static void record(int id, unsigned hp, unsigned hp_max, unsigned mp, unsigned mp_max,
                   unsigned level) {
  uint32_t r = 0x7E2600u + 0x50u * (uint32_t)id;
  pf_w16(r + 0x03, hp);
  pf_w16(r + 0x05, hp_max);
  pf_w16(r + 0x07, mp);
  pf_w16(r + 0x09, mp_max);
  pf_w8(r + 0x12, level);
}

static void field(void) {
  fx_reset(0x2000, 0);
  pf_w8(0x7E2980, 0x00);
  pf_w8(0x7E2981, 0x01);
  pf_w8(0x7E2982, 0x80);
  pf_w8(0x7E2983, 0x03);
  for (uint32_t a = 0x7E2984; a <= 0x7E2989; a++) pf_w8(a, 0x80);
  name_at(0x7E2C23, "Crono");
  name_at(0x7E2C29, "Marle");
  name_at(0x7E2C35, "Robo");
  record(0, 205, 232, 18, 24, 11);
  pf_w16(0x7E2600 + 0x2B, 142);
  pf_w8(0x7E2600 + 0x29, 0x02); /* Iron Blade */
  pf_w8(0x7E2600 + 0x28, 0x5B);
  pf_w8(0x7E2600 + 0x2A, 0x9A); /* an accessory id with no bundled name: shows kind + id */
  record(1, 121, 180, 29, 32, 10);
  record(3, 300, 300, 0, 0, 9);
  pf_w24(0x7E2C53, 1620);
  pf_w16(0x7E0100, 0x006);
  pf_w8(0x7E0402, 42);
  pf_w8(0x7E0403, 1);
  pf_w8(0x7E0117, 0x00);
  pf_w8(0x7E2400, 0xBD);
  pf_w8(0x7E2401, 0x02);
  pf_w8(0x7E2402, 0xC0);
  pf_w8(0x7E2500, 5);
  pf_w8(0x7E2501, 1);
  pf_w8(0x7E2502, 99);
}

int main(int argc, char **argv) {
  if (argc < 2) return 2;
  field();
  CHECK(pf_load(argv[1], "chrono-trigger", SD_CART_HIROM));
  const char *j = fx_tick(1);
  CHECK_PATH(j, "screen", "field");
  CHECK_PATH(j, "ready", "true");
  CHECK_PATH(j, "gold", "1620");
  CHECK_PATH(j, "place", "Gato's Clearing");
  CHECK_PATH(j, "time", "1:42");
  CHECK_PATH(j, "where", "Gato's Clearing · 1:42");
  CHECK_LEN(j, "heroes", 0); /* not in a battle */
  CHECK_LEN(j, "enemies", 0);
  CHECK_LEN(j, "party", 2);
  CHECK_PATH(j, "party[0].name", "Crono");
  CHECK_PATH(j, "party[0].level", "11");
  CHECK_PATH(j, "party[0].hp", "205");
  CHECK_PATH(j, "party[0].hpMax", "232");
  CHECK_PATH(j, "party[0].mpMax", "24");
  CHECK_PATH(j, "party[0].next", "142");
  CHECK_PATH(j, "party[0].weapon", "Iron Blade");
  CHECK_PATH(j, "party[0].accessory", "Accessory");
  CHECK_PATH(j, "party[1].name", "Marle");
  CHECK_LEN(j, "reserve", 1);
  CHECK_PATH(j, "reserve[0].name", "Robo");
  CHECK_PATH(j, "reserve[0].level", "9");
  CHECK_LEN(j, "items", 3);
  CHECK_PATH(j, "items[0].name", "Tonic");
  CHECK_PATH(j, "items[0].count", "5");
  CHECK_PATH(j, "items[2].name", "Ether");
  CHECK_PATH(j, "items[2].slot", "2");
  CHECK_LEN(j, "ui", -1);

  /* The cached inventory follows a changed count and a new item. */
  pf_w8(0x7E2500, 4);
  pf_w8(0x7E2403, 0xBD);
  pf_w8(0x7E2503, 1);
  j = fx_tick(2);
  CHECK_LEN(j, "items", 4);
  CHECK_PATH(j, "items[0].count", "4");
  CHECK_PATH(j, "items[3].slot", "3");
  pf_w8(0x7E2403, 0);
  pf_w8(0x7E2500, 5);

  /* A battle: party HP comes from the battle block, one live enemy in slot 6. */
  pf_w8(0x7E0117, 0x01);
  pf_w8(0x7E5E2D, 0x00);
  pf_w16(0x7E5E30, 61);
  pf_w16(0x7E5E32, 232);
  pf_w8(0x7E5EAD, 0x01);
  pf_w16(0x7E5EB0, 100);
  pf_w16(0x7E5EB2, 180);
  pf_w8(0x7E612D, 0x92);
  pf_w16(0x7E6130, 59);
  pf_w16(0x7E6132, 76);
  j = fx_tick(3);
  CHECK_PATH(j, "screen", "battle");
  CHECK_PATH(j, "ui.navigate", "battle");
  CHECK_PATH(j, "heroes[0].hp", "61");
  CHECK_PATH(j, "heroes[1].hpMax", "180");
  CHECK_LEN(j, "enemies", 1);
  CHECK_PATH(j, "enemies[0].hp", "59");
  CHECK_PATH(j, "enemies[0].hpMax", "76");
  pf_w8(0x7E0117, 0x00);
  j = fx_tick(4);
  CHECK_PATH(j, "ui.back", "true");
  /* The blocks still hold the fight, but nothing is listed after it (or on the overworld). */
  CHECK_LEN(j, "heroes", 0);
  CHECK_LEN(j, "enemies", 0);
  pf_w8(0x7E0117, 0x80);
  CHECK_LEN(fx_tick(4), "enemies", 0);
  pf_w8(0x7E0117, 0x00);
  /* An unnamed place shows the time alone, never a raw id. */
  pf_w16(0x7E0100, 0x123);
  CHECK_PATH(fx_tick(4), "where", "1:42");
  pf_w16(0x7E0100, 0x006);

  /* A leader whose record isn't plausible (level 0: zeroed WRAM before a game is loaded) means no
   * game. */
  pf_w8(0x7E2600 + 0x12, 0);
  j = fx_tick(5);
  CHECK_PATH(j, "ready", "false");
  CHECK_PATH(j, "screen", "title");
  pf_w8(0x7E2600 + 0x12, 11);
  pf_w16(0x7E2600 + 0x05, 0); /* max HP 0: also implausible */
  j = fx_tick(6);
  CHECK_PATH(j, "ready", "false");
  pf_w16(0x7E2600 + 0x05, 232);

  /* An empty party shows the waiting card too. */
  pf_w8(0x7E2980, 0x80);
  pf_w8(0x7E2981, 0x80);
  j = fx_tick(7);
  CHECK_PATH(j, "ready", "false");
  CHECK_PATH(j, "waiting", "true");

  /* No game loaded: the battle flag (noise) switches no page, rising or falling. */
  pf_w8(0x7E0117, 0x01);
  CHECK_LEN(fx_tick(8), "ui", -1);
  pf_w8(0x7E0117, 0x00);
  CHECK_LEN(fx_tick(9), "ui", -1);
  sd_script_unload();
  TEST_EXIT("pack_chrono_trigger");
}
