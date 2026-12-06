/* Rewind through the host API on synthetic cartridges: in-process snapshots restore exactly
 * (including the gamepad's latch/shift state and a mid-handshake SPC700), replaying from any
 * snapshot reproduces the original run, and the history is emptied whenever a snapshot would no
 * longer belong to the running game. */
#include "host.h"
#include "rom_builder.h"
#include "snes_bridge.h"
#include "test.h"

#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>

int sd_test_failures = 0;

#define FRAMES 240
#define INTERVAL 4 /* capture after every 4th frame, as the player does */
#define REPLAY 12  /* frames replayed after each restore */
#define BUDGET (8u * 1024 * 1024)

static char smp_rom_path[1024];
static char pad_rom_path[1024];
static char sa1_rom_path[1024];
static char gsu_rom_path[1024];
static char save_dir[1024];

/* A different button combination every 3 frames. */
static uint32_t input_at(int frame) {
  static const uint32_t pattern[] = {
      SD_BTN_A, 0,        SD_BTN_B | SD_BTN_LEFT, SD_BTN_START, 0, SD_BTN_Y | SD_BTN_UP,
      SD_BTN_X, SD_BTN_R,
  };
  return pattern[(frame / 3) % (int)(sizeof pattern / sizeof pattern[0])];
}

static void run_frame(int frame) {
  int16_t audio[4096];
  sd_core_run_frame(input_at(frame));
  while (sd_core_audio_read(audio, 2048) > 0) {
  }
}

static uint64_t wram_hash(void) {
  size_t size = 0;
  const uint8_t *wram = sd_mem(SD_MEM_WRAM, &size);
  uint64_t hash = 1469598103934665603ull; /* FNV-1a */
  for (size_t i = 0; i < size; i++) hash = (hash ^ wram[i]) * 1099511628211ull;
  return hash;
}

static bool capture_frame(int frame) { return frame % INTERVAL == INTERVAL - 1; }

/* Runs FRAMES frames from power-on, capturing after every INTERVAL-th, and records the WRAM hash
 * after each frame. When `restore_each`, every capture is restored straight away. */
static void run(uint64_t *hashes, bool restore_each) {
  for (int frame = 0; frame < FRAMES; frame++) {
    run_frame(frame);
    if (capture_frame(frame)) {
      CHECK(sd_core_rewind_capture());
      if (restore_each) CHECK(sd_core_rewind_step());
    }
    hashes[frame] = wram_hash();
  }
}

/* Capturing and immediately restoring changes nothing, frame for frame. Both passes start from
 * the same saved state: power-on fills WRAM with random bytes, so two boots differ. */
static void check_capture_restore_is_lossless(const char *rom_path) {
  static uint64_t reference[FRAMES];
  static uint64_t restored[FRAMES];
  CHECK(sd_core_load(rom_path, save_dir));
  CHECK(sd_core_rewind_configure(BUDGET));
  size_t size = sd_core_state_size();
  uint8_t *origin = malloc(size);
  CHECK(origin != NULL);
  if (!origin) {
    sd_core_unload();
    return;
  }
  CHECK(sd_core_state_save(origin, size));
  CHECK(sd_core_state_load(origin, size));
  run(reference, false);
  CHECK(sd_core_state_load(origin, size)); /* also empties the history */
  run(restored, true);
  int diverged = -1;
  for (int frame = 0; frame < FRAMES && diverged < 0; frame++) {
    if (restored[frame] != reference[frame]) diverged = frame;
  }
  if (diverged >= 0) fprintf(stderr, "%s: diverged at frame %d\n", rom_path, diverged);
  CHECK(diverged == -1);
  free(origin);
  sd_core_unload();
}

static void test_capture_restore_is_lossless(void) {
  check_capture_restore_is_lossless(smp_rom_path); /* SPC700 mid-handshake */
  check_capture_restore_is_lossless(pad_rom_path); /* manual pad read across frames */
  check_capture_restore_is_lossless(sa1_rom_path); /* SA-1 coprocessor thread */
  check_capture_restore_is_lossless(gsu_rom_path); /* Super FX coprocessor thread */
}

/* Stepping back lands on each captured moment, newest first, and replaying the same input from
 * there reproduces the original run. Holding on at the oldest moment stays there. */
static void check_rewind_replays_the_run(const char *rom_path) {
  static uint64_t reference[FRAMES];
  CHECK(sd_core_load(rom_path, save_dir));
  CHECK(sd_core_rewind_configure(BUDGET));
  run(reference, false);
  CHECK(sd_core_rewind_count() == FRAMES / INTERVAL);

  int mismatches = 0;
  for (int frame = FRAMES - 1; frame >= 0; frame--) {
    if (!capture_frame(frame)) continue;
    CHECK(sd_core_rewind_step());
    if (wram_hash() != reference[frame]) mismatches++;
    for (int next = frame + 1; next < FRAMES && next <= frame + REPLAY; next++) {
      run_frame(next);
      if (wram_hash() != reference[next]) mismatches++;
    }
  }
  if (mismatches) fprintf(stderr, "%s: %d mismatching frames\n", rom_path, mismatches);
  CHECK(mismatches == 0);
  CHECK(sd_core_rewind_count() == 1);
  CHECK(sd_core_rewind_step()); /* the oldest moment again */
  CHECK(wram_hash() == reference[INTERVAL - 1]);
  CHECK(sd_core_rewind_count() == 1);
  sd_core_unload();
}

static void test_rewind_replays_the_run(void) {
  check_rewind_replays_the_run(smp_rom_path);
  check_rewind_replays_the_run(pad_rom_path);
}

/* After rewinding, new captures continue the history from the restored moment. */
static void test_capture_after_rewind_continues_history(void) {
  CHECK(sd_core_load(smp_rom_path, save_dir));
  CHECK(sd_core_rewind_configure(BUDGET));
  for (int frame = 0; frame < 40; frame++) {
    run_frame(frame);
    if (capture_frame(frame)) CHECK(sd_core_rewind_capture());
  }
  CHECK(sd_core_rewind_count() == 10);
  for (int i = 0; i < 4; i++) CHECK(sd_core_rewind_step());
  CHECK(sd_core_rewind_count() == 6);
  CHECK(sd_core_rewind_capture());
  CHECK(sd_core_rewind_count() == 7);
  sd_core_unload();
}

/* Load state, reset and loading a game empty the history; unload frees it. */
static void test_history_is_cleared_when_it_stops_belonging(void) {
  CHECK(sd_core_load(smp_rom_path, save_dir));
  CHECK(sd_core_rewind_configure(BUDGET));
  size_t size = sd_core_state_size();
  uint8_t *state = malloc(size);
  CHECK(state != NULL);
  if (!state) return;
  CHECK(sd_core_state_save(state, size));
  for (int frame = 0; frame < 8; frame++) {
    run_frame(frame);
    CHECK(sd_core_rewind_capture());
  }
  CHECK(sd_core_rewind_count() == 8);
  CHECK(!sd_core_state_load(state, size - 1)); /* a refused load keeps the history */
  CHECK(sd_core_rewind_count() == 8);
  CHECK(sd_core_state_load(state, size));
  CHECK(sd_core_rewind_count() == 0);

  CHECK(sd_core_rewind_capture());
  CHECK(sd_core_rewind_count() == 1);
  sd_core_reset();
  CHECK(sd_core_rewind_count() == 0);
  CHECK(!sd_core_rewind_step());

  CHECK(sd_core_rewind_capture());
  CHECK(sd_core_load(pad_rom_path, save_dir)); /* switching games */
  CHECK(sd_core_rewind_count() == 0);
  CHECK(!sd_core_rewind_capture()); /* off until configured for this game */
  free(state);
  sd_core_unload();
  CHECK(sd_core_rewind_count() == 0);
}

static void test_rewind_off(void) {
  CHECK(!sd_core_rewind_configure(BUDGET)); /* nothing loaded */
  CHECK(sd_core_load(smp_rom_path, save_dir));
  CHECK(sd_core_rewind_configure(BUDGET));
  CHECK(sd_core_rewind_capture());
  CHECK(sd_core_rewind_configure(0)); /* off: history freed */
  CHECK(sd_core_rewind_count() == 0);
  CHECK(!sd_core_rewind_capture());
  CHECK(!sd_core_rewind_step());
  sd_core_unload();
}

int main(int argc, char **argv) {
  if (argc < 2) {
    fprintf(stderr, "usage: test_rewind <tmpdir>\n");
    return 2;
  }
  mkdir(argv[1], 0755);
  snprintf(smp_rom_path, sizeof smp_rom_path, "%s/rewind-handshake.sfc", argv[1]);
  snprintf(pad_rom_path, sizeof pad_rom_path, "%s/rewind-handshake-pad.sfc", argv[1]);
  snprintf(sa1_rom_path, sizeof sa1_rom_path, "%s/rewind-sa1.sfc", argv[1]);
  snprintf(gsu_rom_path, sizeof gsu_rom_path, "%s/rewind-superfx.sfc", argv[1]);
  snprintf(save_dir, sizeof save_dir, "%s/saves-rewind", argv[1]);
  if (!sd_build_test_handshake_rom(smp_rom_path, false) ||
      !sd_build_test_handshake_rom(pad_rom_path, true) || !sd_build_test_sa1_rom(sa1_rom_path) ||
      !sd_build_test_superfx_rom(gsu_rom_path)) {
    fprintf(stderr, "could not write test ROMs in %s\n", argv[1]);
    return 1;
  }

  test_rewind_off();
  test_capture_restore_is_lossless();
  test_rewind_replays_the_run();
  test_capture_after_rewind_continues_history();
  test_history_is_cleared_when_it_stops_belonging();
  TEST_EXIT("rewind");
}
