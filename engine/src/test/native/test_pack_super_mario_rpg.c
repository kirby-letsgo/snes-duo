#include "pack_fixture.h"

int sd_test_failures = 0;

static void field(void) {
  fx_reset(0x2000, 0x800);
  fx_iram[0x30] = 5;
  fx_iram[0x32] = 2;
  fx_iram[0x112] = 0xFF;
  pf_w8(0x7FF800, 4);
  pf_w16(0x7FF801, 17);
  pf_w16(0x7FF803, 20);
  pf_w8(0x7FF805, 20);
  pf_w8(0x7FF806, 33);
  pf_w8(0x7FF807, 9);
  pf_w8(0x7FF808, 10);
  pf_w8(0x7FF809, 2);
  pf_w16(0x7FF80A, 321);
  pf_w8(0x7FF80C, 0x05);
  pf_w8(0x7FF80D, 0xFF);
  pf_w8(0x7FF80E, 0xFF);
  pf_w8(0x7FF850, 1); /* Mallow (unverified block) */
  pf_w16(0x7FF851, 20);
  pf_w16(0x7FF853, 20);
  pf_w16(0x7FF8AF, 1234);
  pf_w8(0x7FF8B1, 7);
  pf_w8(0x7FF8B2, 10);
  pf_w16(0x7FF8B3, 56);
  pf_w16(0x7EFA91, 32382); /* outside battle: garbage */
  pf_w16(0x7EFA93, 32382);
  pf_w16(0x7EFB11, 32382);
  pf_w16(0x7EFB13, 32382);
  pf_w16(0x7EFB91, 32382);
  pf_w16(0x7EFB93, 32382);
}

int main(int argc, char **argv) {
  if (argc < 2) return 2;
  field();
  CHECK(pf_load(argv[1], "super-mario-rpg", SD_CART_SA1));
  const char *j = fx_tick(1);
  CHECK_PATH(j, "screen", "field");
  CHECK_PATH(j, "fp", "7");
  CHECK_PATH(j, "fpMax", "10");
  CHECK_PATH(j, "coins", "1234");
  CHECK_PATH(j, "frog", "56");
  CHECK_LEN(j, "members", 2);
  CHECK_PATH(j, "members[0].name", "Mario");
  CHECK_PATH(j, "members[0].level", "4");
  CHECK_PATH(j, "members[0].hp", "17");
  CHECK_PATH(j, "members[0].hpMax", "20");
  CHECK_PATH(j, "members[0].exp", "321");
  CHECK_PATH(j, "members[0].note", "");
  CHECK_PATH(j, "members[1].name", "Mallow");
  CHECK_PATH(j, "members[1].note", "(?)");
  CHECK_PATH(j, "stats.attack", "33");
  CHECK_PATH(j, "stats.defense", "9");
  CHECK_PATH(j, "weapon", "#05");
  CHECK_PATH(j, "armor", "-");
  CHECK_LEN(j, "slots", 0);

  /* In battle, slot 1 holds sane numbers. */
  pf_w16(0x7EFA91, 16);
  pf_w16(0x7EFA93, 20);
  j = fx_tick(2);
  CHECK_LEN(j, "slots", 1);
  CHECK_PATH(j, "slots[0].label", "Mario");
  CHECK_PATH(j, "slots[0].hp", "16");
  pf_w16(0x7EFB11, 30);
  pf_w16(0x7EFB13, 72);
  j = fx_tick(20);
  CHECK_LEN(j, "slots", 2);
  CHECK_PATH(j, "slots[1].label", "Mallow ?");

  /* A full party of five: Mario, then the join order. */
  fx_iram[0x32] = 5;
  j = fx_tick(21);
  CHECK_LEN(j, "members", 5);
  CHECK_PATH(j, "members[4].name", "Toadstool");

  /* A cutscene, then the title (room 0). */
  fx_iram[0x112] = 0xEF;
  j = fx_tick(3);
  CHECK_PATH(j, "screen", "cutscene");
  fx_iram[0x30] = 0;
  j = fx_tick(4);
  CHECK_PATH(j, "screen", "title");
  CHECK_PATH(j, "ready", "false");
  sd_script_unload();
  TEST_EXIT("pack_super_mario_rpg");
}
