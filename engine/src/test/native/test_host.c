#include "host.h"
#include "rom_builder.h"
#include "snes_bridge.h"
#include "test.h"

#include <stdio.h>
#include <stdlib.h>
#include <sys/stat.h>

int sd_test_failures = 0;

static char rom_path[1024];
static char save_dir[1024];
static char srm_path[1100];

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
  void *state = malloc(size);
  CHECK(sd_core_state_save(state, size));
  size_t wram_size = 0;
  uint8_t *wram = sd_wram(&wram_size);
  for (int i = 0; i < 5; i++) sd_core_run_frame(0);
  uint8_t first = wram[0x10];
  CHECK(sd_core_state_load(state, size));
  for (int i = 0; i < 5; i++) sd_core_run_frame(0);
  CHECK(wram[0x10] == first);
  free(state);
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

int main(int argc, char **argv) {
  if (argc < 2) {
    fprintf(stderr, "usage: test_host <tmpdir>\n");
    return 2;
  }
  mkdir(argv[1], 0755);
  snprintf(rom_path, sizeof rom_path, "%s/game.sfc", argv[1]);
  snprintf(save_dir, sizeof save_dir, "%s/saves", argv[1]);
  snprintf(srm_path, sizeof srm_path, "%s/game.srm", save_dir);
  mkdir(save_dir, 0755);
  remove(srm_path);
  if (!sd_build_test_rom(rom_path)) {
    fprintf(stderr, "could not write %s\n", rom_path);
    return 1;
  }

  test_missing_rom_fails();
  test_load_and_run_produces_video();
  test_audio_is_produced();
  test_sram_and_wram_bridge();
  test_state_round_trip_is_deterministic();
  test_unload_writes_srm();
  TEST_EXIT("host");
}
