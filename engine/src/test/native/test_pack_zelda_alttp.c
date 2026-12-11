#include "pack_fixture.h"

int sd_test_failures = 0;

/* A file in progress on the overworld: 5.5/10 hearts, a few items, Hyrule Castle and Eastern done.
 */
static void overworld(void) {
  fx_reset(0x2000, 0);
  pf_w8(0x7E0010, 0x09);
  pf_w8(0x7E040C, 0xFF);
  pf_w8(0x7E0FFF, 0);
  pf_w8(0x7EF36D, 0x2C);
  pf_w8(0x7EF36C, 0x50);
  pf_w8(0x7EF36E, 0x40);
  pf_w16(0x7EF360, 212);
  pf_w8(0x7EF343, 8);
  pf_w8(0x7EF377, 23);
  pf_w8(0x7EF370, 1);
  pf_w8(0x7EF36B, 3);
  pf_w8(0x7EF340, 2); /* bow */
  pf_w8(0x7EF342, 1); /* hookshot */
  pf_w8(0x7EF34A, 1); /* lamp */
  pf_w8(0x7EF34C, 2); /* flute */
  pf_w8(0x7EF353, 1); /* mirror slot, value 1 = the letter */
  pf_w8(0x7EF34F, 1); /* bottle shown */
  pf_w8(0x7EF35C, 3); /* red potion */
  pf_w8(0x7EF35D, 2); /* empty bottle */
  pf_w8(0x7E0202, 3); /* Y = hookshot */
  pf_w8(0x7EF359, 2); /* master sword */
  pf_w8(0x7EF35A, 1);
  pf_w8(0x7EF35B, 1); /* blue mail */
  pf_w8(0x7EF354, 1);
  pf_w8(0x7EF355, 1);
  pf_w8(0x7EF357, 1);
  pf_w8(0x7EF374, 0x05);    /* wisdom + courage */
  pf_w8(0x7EF37A, 0x03);    /* two crystals */
  pf_w16(0x7EF364, 0x4000); /* compass: castle */
  pf_w16(0x7EF366, 0x2000); /* big key: eastern */
  pf_w16(0x7EF368, 0x6000); /* map: castle + eastern */
  pf_w8(0x7EF37C, 2);       /* castle keys (slot 0, the vanilla quirk) */
  pf_w8(0x7EF37E, 1);       /* eastern keys */
}

int main(int argc, char **argv) {
  if (argc < 2) return 2;
  overworld();
  CHECK(pf_load(argv[1], "zelda-alttp", SD_CART_LOROM));
  const char *j = fx_tick(1);
  CHECK_PATH(j, "screen", "field");
  CHECK_PATH(j, "ready", "true");
  CHECK_PATH(j, "tab.items", "true");
  CHECK_PATH(j, "health", "44");
  CHECK_PATH(j, "healthMax", "80");
  CHECK_PATH(j, "hearts", "5\xc2\xbd / 10");
  CHECK_PATH(j, "magic", "64");
  CHECK_PATH(j, "magicCost", "");
  CHECK_PATH(j, "rupees", "212");
  CHECK_PATH(j, "bombsMax", "15");
  CHECK_PATH(j, "arrowsMax", "30");
  CHECK_PATH(j, "heartPieces", "3");
  CHECK_PATH(j, "yItem", "Hookshot");
  CHECK_LEN(j, "items", 20);
  CHECK_PATH(j, "items[0].name", "Bow");
  CHECK_PATH(j, "items[0].owned", "true");
  CHECK_PATH(j, "items[1].owned", "false");
  CHECK_PATH(j, "items[2].equipped", "true");
  CHECK_PATH(j, "items[3].name", "Bombs");
  CHECK_PATH(j, "items[12].name", "Flute");
  CHECK_PATH(j, "items[15].name", "Bottle");
  CHECK_PATH(j, "items[19].name", "Letter");
  CHECK_PATH(j, "gear[0].name", "Master Sword");
  CHECK_PATH(j, "gear[2].name", "Blue Mail");
  CHECK_LEN(j, "bottles", 2);
  CHECK_PATH(j, "bottles[0].name", "Red Potion");
  CHECK_PATH(j, "pendants[0].icon", "atlas:icons#pendant-green");
  CHECK_PATH(j, "pendants[1].icon", "atlas:icons#pendant-empty");
  CHECK_PATH(j, "pendants[2].icon", "atlas:icons#pendant-red");
  CHECK_PATH(j, "crystalCount", "2");
  CHECK_PATH(j, "world", "Light World");
  CHECK_LEN(j, "dungeons", 13);
  CHECK_PATH(j, "dungeons[0].name", "Castle");
  CHECK_PATH(j, "dungeons[0].map", "true");
  CHECK_PATH(j, "dungeons[0].compass", "true");
  CHECK_PATH(j, "dungeons[0].bigKey", "false");
  CHECK_PATH(j, "dungeons[0].keys", "2");
  CHECK_PATH(j, "dungeons[1].bigKey", "true");
  CHECK_PATH(j, "dungeons[1].keys", "1");
  CHECK_PATH(j, "dungeons[1].here", "false");
  CHECK_LEN(j, "ui", -1);

  /* Into the Eastern Palace: live key count, the row lights up, the page switches once. */
  pf_w8(0x7E0010, 0x07);
  pf_w8(0x7E040C, 0x04);
  pf_w8(0x7EF36F, 3);
  j = fx_tick(2);
  CHECK_PATH(j, "screen", "dungeon");
  CHECK_PATH(j, "dungeons[1].keys", "3");
  CHECK_PATH(j, "dungeons[1].here", "true");
  CHECK_PATH(j, "dungeonName", "Eastern");
  CHECK_PATH(j, "ui.navigate", "dungeons");
  j = fx_tick(3);
  CHECK_LEN(j, "ui", -1);
  /* The item menu inside the dungeon (module $0E) keeps the page: no navigation either way. */
  pf_w8(0x7E0010, 0x0E);
  j = fx_tick(30);
  CHECK_PATH(j, "screen", "menu");
  CHECK_LEN(j, "ui", -1);
  pf_w8(0x7E0010, 0x07);
  j = fx_tick(31);
  CHECK_LEN(j, "ui", -1);
  pf_w8(0x7E0010, 0x09);
  pf_w8(0x7E040C, 0xFF);
  j = fx_tick(4);
  CHECK_PATH(j, "ui.back", "true");

  /* Reloading starts fresh (edge() state lives in the Lua state). */
  CHECK(pf_load(argv[1], "zelda-alttp", SD_CART_LOROM));

  /* No file loaded: only the waiting card. */
  pf_w8(0x7E0010, 0x01);
  j = fx_tick(5);
  CHECK_PATH(j, "screen", "title");
  CHECK_LEN(j, "ui", -1);
  CHECK_PATH(j, "ready", "false");
  CHECK_PATH(j, "waiting", "true");

  /* Power-on noise (seen in the ROM smoke run): a dungeon module and slot, but an impossible max
   * health. Not a loaded file, so no page switch either. */
  pf_w8(0x7E0010, 0x07);
  pf_w8(0x7E040C, 0x12);
  pf_w8(0x7EF36C, 0xED);
  j = fx_tick(6);
  CHECK_PATH(j, "ready", "false");
  CHECK_LEN(j, "ui", -1);
  pf_w8(0x7EF36C, 0x18); /* three hearts, two and a half full: a real file */
  pf_w8(0x7EF36D, 0x14);
  j = fx_tick(7);
  CHECK_PATH(j, "ready", "true");
  CHECK_PATH(j, "ui.navigate", "dungeons");

  /* Each other impossible value alone also means noise. Leaving the dungeon that way shows the
   * waiting card but switches no page while not ready. */
  static const struct {
    uint32_t addr;
    unsigned value;
  } NOISE[] = {{0x7EF36D, 0x19}, {0x7EF36B, 4}, {0x7EF36E, 0x81}, {0x7E0FFF, 2}};
  for (size_t i = 0; i < sizeof(NOISE) / sizeof(NOISE[0]); i++) {
    unsigned saved = fx_wram[NOISE[i].addr - 0x7E0000u];
    pf_w8(NOISE[i].addr, NOISE[i].value);
    j = fx_tick(8 + 2 * (int64_t)i);
    CHECK_PATH(j, "ready", "false");
    CHECK_LEN(j, "ui", -1);
    pf_w8(NOISE[i].addr, saved);
    j = fx_tick(9 + 2 * (int64_t)i);
    CHECK_PATH(j, "ready", "true");
    CHECK_PATH(j, "ui.navigate", "dungeons"); /* back in the dungeon: the edge rises again */
  }

  /* The death spin (or a fairy revive) runs in the dungeon module with no health left: still the
   * same file, so the card stays and the page doesn't flip back. */
  pf_w8(0x7EF36D, 0);
  j = fx_tick(19);
  CHECK_PATH(j, "ready", "true");
  CHECK_LEN(j, "ui", -1);

  /* Game over keeps the file with no health left. */
  pf_w8(0x7E0010, 0x12);
  pf_w8(0x7EF36D, 0);
  j = fx_tick(20);
  CHECK_PATH(j, "screen", "gameover");
  CHECK_PATH(j, "ready", "true");
  sd_script_unload();
  TEST_EXIT("pack_zelda_alttp");
}
