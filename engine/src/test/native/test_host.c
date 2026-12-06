#include "bsnes_libretro.h"
#include "host.h"
#include "rom_builder.h"
#include "snes_bridge.h"
#include "test.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

int sd_test_failures = 0;

static char rom_path[1024];
static char save_dir[1024];
static char srm_path[1100];
static char pal_rom_path[1024];
static char pal_save_dir[1024];

static void test_missing_rom_fails(void) {
  CHECK(!sd_core_load("/nonexistent/game.sfc", save_dir));
  CHECK(!sd_core_loaded());
}

static void test_load_and_run_produces_video(void) {
  CHECK(sd_core_load(rom_path, save_dir));
  CHECK(sd_core_loaded());
  CHECK(sd_core_fps() > 60.0 && sd_core_fps() < 60.2);
  sd_core_run_frame(0);
  int w = 0, h = 0;
  const uint32_t *px = sd_core_video(&w, &h);
  CHECK(px != NULL);
  CHECK(w >= 256);
  CHECK(h >= 224);
}

static void test_audio_is_produced(void) {
  for (int i = 0; i < 10; i++) sd_core_run_frame(0);
  int16_t buf[4096];
  CHECK(sd_core_audio_read(buf, 2048) > 0);
}

static void test_sram_and_wram_bridge(void) {
  size_t sram_size = 0;
  uint8_t *sram = sd_sram(&sram_size);
  CHECK(sram != NULL);
  CHECK(sram_size == 2048);
  CHECK(sram != NULL && sram[0] == 0x42);

  size_t wram_size = 0;
  uint8_t *wram = sd_wram(&wram_size);
  CHECK(wram_size == 128 * 1024);
  int changed = 0;
  uint8_t last = wram[0x10];
  for (int i = 0; i < 5; i++) {
    sd_core_run_frame(0);
    if (wram[0x10] != last) changed = 1;
    last = wram[0x10];
  }
  CHECK(changed);
}

static void test_state_round_trip_is_deterministic(void) {
  size_t size = sd_core_state_size();
  CHECK(size > 0);
  CHECK(sd_core_state_size() == size);
  /* A larger buffer is fine for saving; loading needs exactly one state. */
  uint8_t *state = calloc(1, size + 16);
  CHECK(state != NULL);
  if (!state) return;
  CHECK(!sd_core_state_save(state, size - 1));
  CHECK(sd_core_state_save(state, size + 16));
  CHECK(!sd_core_state_load(state, size - 1));
  CHECK(!sd_core_state_load(state, size + 1));

  size_t wram_size = 0;
  uint8_t *wram = sd_wram(&wram_size);
  uint8_t *first = malloc(wram_size);
  CHECK(first != NULL);
  if (!first) {
    free(state);
    return;
  }
  for (int i = 0; i < 5; i++) sd_core_run_frame(0);
  memcpy(first, wram, wram_size);
  CHECK(sd_core_state_load(state, size));
  for (int i = 0; i < 5; i++) sd_core_run_frame(0);
  CHECK(memcmp(wram, first, wram_size) == 0);
  free(first);
  free(state);
}

/* Holds buttons for 3 frames: auto-joypad read latches them during vblank. */
static void hold(uint32_t buttons) {
  for (int i = 0; i < 3; i++) sd_core_run_frame(buttons);
}

static void test_input_reaches_the_game(void) {
  size_t wram_size = 0;
  uint8_t *wram = sd_wram(&wram_size);
  hold(SD_BTN_A);
  CHECK(wram[0x12] & 0x80); /* JOY1L bit 7: A */
  CHECK(!(wram[0x13] & 0x80));
  hold(SD_BTN_B);
  CHECK(wram[0x13] & 0x80); /* JOY1H bit 7: B */
  CHECK(!(wram[0x12] & 0x80));
  hold(SD_BTN_START | SD_BTN_LEFT | SD_BTN_R);
  CHECK(wram[0x13] == 0x12); /* Start | Left */
  CHECK(wram[0x12] == 0x10); /* R */
  hold(0);
  CHECK(wram[0x12] == 0);
  CHECK(wram[0x13] == 0);
}

static void test_unload_writes_srm(void) {
  sd_core_unload();
  CHECK(!sd_core_loaded());
  FILE *f = fopen(srm_path, "rb");
  CHECK(f != NULL);
  if (f) {
    CHECK(fgetc(f) == 0x42);
    fclose(f);
  }
}

static void drain_audio(void) {
  int16_t buf[4096];
  while (sd_core_audio_read(buf, 2048) > 0) {
  }
}

/* A PAL game leaves bsnes's audio batch partly filled past the NTSC flush point; the next NTSC
 * game must still produce audio (and not overrun bsnes's buffer). */
static void test_pal_then_ntsc(void) {
  struct stat st;
  unsigned index = 0, max = 0;
  CHECK(sd_core_load(pal_rom_path, pal_save_dir));
  sd_bsnes_audio_batch(&index, &max);
  CHECK(index == 0);
  CHECK(max == 48000 / 50 * 2); /* PAL flush point, even after an NTSC game */
  CHECK(stat(pal_save_dir, &st) == 0 && S_ISDIR(st.st_mode)); /* created by sd_core_load */
  CHECK(sd_core_fps() > 49.9 && sd_core_fps() < 50.1);
  for (int i = 0; i < 10; i++) sd_core_run_frame(0);
  int16_t buf[4096];
  CHECK(sd_core_audio_read(buf, 2048) > 0);

  sd_bsnes_audio_batch(&index, &max);
  CHECK(index > 0 && index < max); /* a partial batch is pending */

  CHECK(sd_core_load(rom_path, save_dir));
  CHECK(sd_core_fps() > 60.0 && sd_core_fps() < 60.2);
  sd_bsnes_audio_batch(&index, &max);
  CHECK(index == 0);
  CHECK(max == 48000 / 60 * 2);
  drain_audio();
  for (int i = 0; i < 10; i++) sd_core_run_frame(0);
  CHECK(sd_core_audio_read(buf, 2048) > 0);
  sd_core_unload();
}

static void test_output_rate_survives_reload(void) {
  sd_core_set_output_rate(24000.0);
  CHECK(sd_core_load(rom_path, save_dir));
  drain_audio();
  for (int i = 0; i < 30; i++) sd_core_run_frame(0); /* fits the 16384-frame ring */
  int16_t buf[2 * 8192];
  size_t total = 0, n;
  while ((n = sd_core_audio_read(buf, 8192)) > 0) total += n;
  /* 30 frames ~= 0.5 s: ~12000 frames at 24 kHz vs ~24000 at 48 kHz (allow for bsnes's
   * 800-frame batches). */
  CHECK(total > 10000 && total < 14000);
  sd_core_unload();
  sd_core_set_output_rate(48000.0);
}

static void test_save_dir_too_long_is_rejected(void) {
  char long_dir[2048];
  memset(long_dir, 'a', sizeof long_dir - 1);
  long_dir[0] = '/';
  long_dir[sizeof long_dir - 1] = '\0';
  CHECK(!sd_core_load(rom_path, long_dir));
  CHECK(!sd_core_loaded());
}

int main(int argc, char **argv) {
  if (argc < 2) {
    fprintf(stderr, "usage: test_host <tmpdir>\n");
    return 2;
  }
  mkdir(argv[1], 0755);
  snprintf(rom_path, sizeof rom_path, "%s/game.sfc", argv[1]);
  snprintf(save_dir, sizeof save_dir, "%s/saves", argv[1]);
  snprintf(srm_path, sizeof srm_path, "%s/game.srm", save_dir);
  snprintf(pal_rom_path, sizeof pal_rom_path, "%s/pal.sfc", argv[1]);
  snprintf(pal_save_dir, sizeof pal_save_dir, "%s/saves-pal", argv[1]);
  mkdir(save_dir, 0755);
  remove(srm_path);
  char pal_srm[1100];
  snprintf(pal_srm, sizeof pal_srm, "%s/pal.srm", pal_save_dir);
  remove(pal_srm);
  rmdir(pal_save_dir);
  if (!sd_build_test_rom(rom_path, false) || !sd_build_test_rom(pal_rom_path, true)) {
    fprintf(stderr, "could not write test ROMs in %s\n", argv[1]);
    return 1;
  }

  test_missing_rom_fails();
  test_load_and_run_produces_video();
  test_audio_is_produced();
  test_sram_and_wram_bridge();
  test_state_round_trip_is_deterministic();
  test_input_reaches_the_game();
  test_unload_writes_srm();
  test_save_dir_too_long_is_rejected();
  test_pal_then_ntsc();
  test_output_rate_survives_reload();
  TEST_EXIT("host");
}
