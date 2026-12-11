#include "pack_fixture.h"

int sd_test_failures = 0;

static const unsigned DRIVERS[8] = {0x00, 0x08, 0x06, 0x0E, 0x0A, 0x0C, 0x02, 0x04};
static const unsigned RANKS[8] = {0x1100, 0x1000, 0x1200, 0x1300, 0x1400, 0x1500, 0x1600, 0x1700};

static void bcd3(uint32_t bus, unsigned h, unsigned s, unsigned m) {
  pf_w8(bus, h);
  pf_w8(bus + 1, s);
  pf_w8(bus + 2, m);
}

static void racing(void) {
  fx_reset(0x800, 0);
  pf_w8(0x7E0036, 0x02);
  pf_w8(0x7E002C, 0x00);
  pf_w8(0x7E0030, 0x02);
  pf_w8(0x7E0150, 0);
  pf_w8(0x7E0152, 1);
  pf_w8(0x7E0124, 0x13);
  pf_w8(0x7E0154, 4);
  pf_w8(0x7E1040, 0x02);
  for (int slot = 0; slot < 8; slot++) {
    uint32_t base = 0x7E1000u + 0x100u * (uint32_t)slot;
    pf_w8(base + 0x12, DRIVERS[slot]);
    pf_w8(base + 0xC1, slot < 4 ? 0x82 : 0x81);
    pf_w16(0x7E010E + 2u * (uint32_t)slot, RANKS[slot]);
  }
  pf_w8(0x7E10F0, 6);
  pf_w8(0x7E11F0, 9);
  pf_w8(0x7E0E00, 7);
  pf_w8(0x7E0D71, 0xC0);
  pf_w8(0x7E0D70, 4);
  pf_w8(0x7E0101, 0x99);
  pf_w8(0x7E0102, 0x45);
  pf_w8(0x7E0104, 0x00);
  bcd3(0x7E1D20, 0x38, 0x24, 0x00);
  bcd3(0x7E1D24, 0x45, 0x17, 0x00);
}

/* Ticks P1's lap byte through [from]..[to], one step per tick from frame [*frame]. */
static void laps_through(unsigned from, unsigned to, int64_t *frame) {
  for (unsigned b = from; b <= to; b++) {
    pf_w8(0x7E10C1, b);
    fx_tick((*frame)++);
  }
}

/* Writes a finished race: five lap times (hundredths of [lap1]) and a total. */
static void finish(unsigned total_s, unsigned total_h) {
  bcd3(0x7E1D28, 0x76, 0x18, 0x00);
  bcd3(0x7E1D2C, 0x22, 0x18, 0x00);
  bcd3(0x7E1D30, 0x09, 0x19, 0x00);
  bcd3(0x7E1D34, total_h, total_s, 0x01);
  pf_w8(0x7E10C1, 0x85);
}

int main(int argc, char **argv) {
  if (argc < 2) return 2;
  racing();
  CHECK(pf_load(argv[1], "super-mario-kart", SD_CART_HIROM));
  int64_t frame = 100;
  pf_w8(0x7E10C1, 0x7F); /* on the grid, behind the line */
  const char *j = fx_tick(frame++);
  CHECK_PATH(j, "screen", "race");
  CHECK_PATH(j, "ui.navigate", "race");
  laps_through(0x80, 0x82, &frame);
  j = fx_tick(frame++);
  CHECK_PATH(j, "cup", "MUSHROOM CUP");
  CHECK_PATH(j, "cc", "100cc");
  CHECK_PATH(j, "course", "DONUT PLAINS 1");
  CHECK_PATH(j, "round", "ROUND 2");
  CHECK_PATH(j, "lives", "3");
  CHECK_PATH(j, "place", "2");
  CHECK_PATH(j, "suffix", "nd");
  CHECK_PATH(j, "lap", "3/5");
  CHECK_PATH(j, "coins", "07");
  CHECK_PATH(j, "item", "GREEN SHELL");
  CHECK_PATH(j, "time", "0'45\\\"99");
  CHECK_LEN(j, "laps", 2);
  CHECK_PATH(j, "laps[0].time", "0'24\\\"38");
  CHECK_PATH(j, "laps[1].best", "true");
  CHECK_LEN(j, "standings", 8);
  CHECK_PATH(j, "standings[0].name", "DK JR");
  CHECK_PATH(j, "standings[0].pos", "1");
  CHECK_PATH(j, "standings[1].name", "MARIO");
  CHECK_PATH(j, "standings[1].you", "true");
  CHECK_PATH(j, "standings[1].lap", "3");
  CHECK_PATH(j, "standings[3].top", "true");
  CHECK_PATH(j, "standings[4].top", "false");
  CHECK_PATH(j, "isGP", "true");
  CHECK_PATH(j, "isRace", "true");
  CHECK_PATH(j, "totalShown", "0'45\\\"99");
  CHECK_PATH(j, "cupStandings[0].name", "DK JR");
  CHECK_PATH(j, "cupStandings[0].points", "9");
  CHECK_PATH(j, "cupStandings[1].name", "MARIO");
  CHECK_PATH(j, "cupStandings[2].name", "PEACH");

  /* Finished after every lap step was seen: total time, and the first records for this course. */
  laps_through(0x83, 0x84, &frame);
  finish(0x37, 0x90);
  j = fx_tick(frame++);
  CHECK_PATH(j, "finished", "true");
  CHECK_LEN(j, "laps", 5);
  CHECK_PATH(j, "total", "1'37\\\"90");
  CHECK_PATH(j, "recordLap", "0'17\\\"45");
  CHECK_PATH(j, "recordRace", "1'37\\\"90");
  CHECK_PATH(j, "newRecord", "true");
  CHECK_LEN(j, "records", 1);
  CHECK_PATH(j, "records[0].course", "DONUT PLAINS 1");

  CHECK_PATH(j, "totalShown", "1'37\\\"90");

  /* The results screen opens the cup page in Grand Prix only. */
  pf_w8(0x7E0036, 0x0A);
  j = fx_tick(frame++);
  CHECK_PATH(j, "screen", "results");
  CHECK_PATH(j, "ui.navigate", "cup");
  pf_w8(0x7E0036, 0x02);
  fx_tick(frame++);
  pf_w8(0x7E002C, 0x04); /* Time Trial: no cup page */
  pf_w8(0x7E0036, 0x0A);
  j = fx_tick(frame++);
  CHECK_PATH(j, "isGP", "false");
  CHECK_PATH(j, "isRace", "false"); /* Time Trial: no standings, place or laps */
  CHECK_LEN(j, "ui", -1);

  /* Battle mode: also hidden. */
  pf_w8(0x7E002C, 0x06);
  pf_w8(0x7E0036, 0x0E);
  j = fx_tick(frame++);
  CHECK_PATH(j, "screen", "battle");
  CHECK_PATH(j, "isRace", "false");
  pf_w8(0x7E002C, 0x02); /* Match Race shows them */
  pf_w8(0x7E0036, 0x02);
  CHECK_PATH(fx_tick(frame++), "isRace", "true");

  pf_w8(0x7E0036, 0x04);
  j = fx_tick(frame++);
  CHECK_PATH(j, "ready", "false");

  /* A slower race on the same course doesn't overwrite the records. */
  pf_w8(0x7E002C, 0x00);
  pf_w8(0x7E0036, 0x02);
  frame = 200;
  laps_through(0x7F, 0x84, &frame);
  bcd3(0x7E1D20, 0x50, 0x25, 0x00); /* every lap slower than 0'17"45 */
  bcd3(0x7E1D24, 0x10, 0x19, 0x00);
  finish(0x45, 0x00); /* 1'45"00 */
  j = fx_tick(frame++);
  CHECK_PATH(j, "newRecord", "false");
  CHECK_PATH(j, "recordLap", "0'17\\\"45");
  CHECK_PATH(j, "recordRace", "1'37\\\"90");

  /* Faster, but joined mid-race (a loaded state: the lap byte skipped from $81 to $83): no save. */
  pf_w8(0x7E0036, 0x04);
  fx_tick(frame++);
  pf_w8(0x7E0036, 0x02);
  pf_w8(0x7E10C1, 0x7F);
  fx_tick(frame++);
  laps_through(0x80, 0x81, &frame);
  laps_through(0x83, 0x84, &frame);
  bcd3(0x7E1D20, 0x00, 0x15, 0x00);
  finish(0x30, 0x00);
  j = fx_tick(frame++);
  CHECK_PATH(j, "newRecord", "false");
  CHECK_PATH(j, "recordRace", "1'37\\\"90");

  /* Faster with every step, but the race timer reads zero (not a timed race): no save. */
  pf_w8(0x7E0036, 0x04);
  fx_tick(frame++);
  pf_w8(0x7E0036, 0x02);
  laps_through(0x7F, 0x84, &frame);
  pf_w8(0x7E0101, 0);
  pf_w8(0x7E0102, 0);
  pf_w8(0x7E0104, 0);
  finish(0x30, 0x00);
  j = fx_tick(frame++);
  CHECK_PATH(j, "newRecord", "false");
  CHECK_PATH(j, "recordRace", "1'37\\\"90");

  /* The same faster race with the timer running is a new record. */
  pf_w8(0x7E0036, 0x04);
  fx_tick(frame++);
  pf_w8(0x7E0036, 0x02);
  pf_w8(0x7E0102, 0x30);
  pf_w8(0x7E0104, 0x01);
  laps_through(0x7F, 0x84, &frame);
  finish(0x30, 0x00);
  j = fx_tick(frame++);
  CHECK_PATH(j, "newRecord", "true");
  CHECK_PATH(j, "recordRace", "1'30\\\"00");
  CHECK_PATH(j, "recordLap", "0'15\\\"00");
  CHECK_PATH(j, "zero", "0"); /* the checkered strip's binding */

  /* Records belong to a mode and class: 150cc and Time Trial on the same course have none yet. */
  pf_w8(0x7E0030, 0x04);
  j = fx_tick(frame++);
  CHECK_PATH(j, "recordRace", "-'--\\\"--");
  CHECK_LEN(j, "records", 0);
  pf_w8(0x7E0030, 0x02);
  pf_w8(0x7E002C, 0x04);
  CHECK_LEN(fx_tick(frame++), "records", 0);
  pf_w8(0x7E002C, 0x00);
  j = fx_tick(frame++);
  CHECK_PATH(j, "recordRace", "1'30\\\"00");
  CHECK_LEN(j, "records", 1);

  /* Power-on noise (seen in the ROM smoke run): the race screen with an unknown mode, class or
   * course is no race, and switches no page. */
  static const struct {
    uint32_t addr;
    unsigned value;
  } NOISE[] = {
      {0x7E002C, 0x01}, {0x7E002C, 0x08}, {0x7E0030, 0x06}, {0x7E0030, 0x03}, {0x7E0124, 0x18}};
  for (size_t i = 0; i < sizeof(NOISE) / sizeof(NOISE[0]); i++) {
    racing();
    CHECK(pf_load(argv[1], "super-mario-kart", SD_CART_HIROM));
    pf_w8(NOISE[i].addr, NOISE[i].value);
    j = fx_tick(frame++);
    CHECK_PATH(j, "ready", "false");
    CHECK_LEN(j, "ui", -1);
  }
  sd_script_unload();
  TEST_EXIT("pack_super_mario_kart");
}
