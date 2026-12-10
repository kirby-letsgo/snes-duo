/* Save-state regression tests on the synthetic handshake cartridges (rom_builder_handshake.c).
 *
 * Each scenario runs the same frames twice from power-on with the same input:
 *   reference: save a state after every frame and discard it;
 *   round trip: save a state after every frame and load it straight back.
 * A lossless save/load leaves the round trip identical to the reference on every frame. A state
 * saved with the SMP mid-instruction (bsnes "Fast" runToSave) loses an SPC700 port access, so the
 * sums disagree or the handshake hangs; a state that drops the gamepad's latch/shift state changes
 * the manually read pad bits. */
#include "bsnes_libretro.h"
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

#define FRAMES 200
#define PROGRESS_WINDOW 60 /* frames over which the ack counter must advance */

static char smp_rom_path[1024];
static char pad_rom_path[1024];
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
  const uint8_t *wram = sd_wram(&size);
  uint64_t hash = 1469598103934665603ull; /* FNV-1a */
  for (size_t i = 0; i < size; i++) hash = (hash ^ wram[i]) * 1099511628211ull;
  return hash;
}

static unsigned wram16(unsigned address) {
  size_t size = 0;
  const uint8_t *wram = sd_wram(&size);
  return wram[address] | (unsigned)wram[address + 1] << 8;
}

static unsigned wram8(unsigned address) {
  size_t size = 0;
  return sd_wram(&size)[address];
}

/* Runs both passes; returns the first frame where they differ, or -1. */
static int round_trip_divergence(const char *rom_path) {
  static uint64_t reference[FRAMES];
  static unsigned acks_at[FRAMES];
  CHECK(sd_core_load(rom_path, save_dir));
  size_t size = sd_core_state_size();
  uint8_t *origin = malloc(size);
  uint8_t *state = malloc(size);
  CHECK(origin && state);
  if (!origin || !state) {
    free(origin);
    free(state);
    sd_core_unload();
    return 0;
  }
  CHECK(sd_core_state_save(origin, size));

  int diverged = -1;
  for (int pass = 0; pass < 2 && diverged < 0; pass++) {
    CHECK(sd_core_state_load(origin, size));
    for (int frame = 0; frame < FRAMES; frame++) {
      run_frame(frame);
      CHECK(sd_core_state_save(state, size));
      if (pass == 0) {
        reference[frame] = wram_hash();
        acks_at[frame] = wram16(0x10);
        continue;
      }
      CHECK(sd_core_state_load(state, size));
      if (wram_hash() != reference[frame]) {
        fprintf(stderr, "%s: diverged at frame %d (acks %u vs %u, mismatches %u)\n", rom_path,
                frame, wram16(0x10), acks_at[frame], wram16(0x12));
        diverged = frame;
        break;
      }
    }
  }

  if (diverged < 0) {
    CHECK(wram8(0x1A) == 0x5A);        /* the SPC700 program is running */
    CHECK(wram16(0x12) == 0);          /* no lost or replayed SPC700 port access */
    CHECK(wram16(0x14) + 2 >= FRAMES); /* NMI kept firing */
    CHECK(wram16(0x10) != acks_at[FRAMES - PROGRESS_WINDOW]); /* the handshake did not hang */
  }
  free(origin);
  free(state);
  sd_core_unload();
  return diverged;
}

/* Fast runToSave leaves the SMP mid-$F4/$F5 access (fixed by the Strict serialization method). */
static void test_cpu_smp_handshake_survives_save_load_every_frame(void) {
  CHECK(round_trip_divergence(smp_rom_path) == -1);
}

/* bsnes drops the gamepad's latch/shift state (fixed by host.c's pad trailer). */
static void test_manual_pad_read_survives_save_load_every_frame(void) {
  CHECK(round_trip_divergence(pad_rom_path) == -1);
}

/* sd_core_state_size() includes the pad trailer; a legacy state (just the bsnes part, saved
 * before the trailer existed) still loads; any other size is refused. */
static void test_state_size_includes_pad_trailer_and_legacy_states_load(void) {
  CHECK(sd_core_load(smp_rom_path, save_dir));
  char method[16];
  CHECK(sd_bsnes_test_configuration("System/Serialization/Method", method, sizeof method));
  CHECK(strcmp(method, "Strict") == 0); /* "Fast" can save the SMP mid-instruction */
  for (int frame = 0; frame < 30; frame++) run_frame(frame);
  size_t size = sd_core_state_size();
  size_t trailer = sd_pad_state_size();
  CHECK(trailer == 12);
  CHECK(size > trailer);
  uint8_t *state = malloc(size);
  CHECK(state != NULL);
  if (state) {
    CHECK(sd_core_state_save(state, size));
    CHECK(sd_core_state_load(state, size));
    CHECK(sd_core_state_load(state, size - trailer)); /* legacy layout */
    CHECK(!sd_core_state_load(state, size - trailer - 1));
    CHECK(!sd_core_state_load(state, size - 1));
    free(state);
  }
  sd_core_unload();
}

static void put_u32le(uint8_t *p, uint32_t v) {
  for (int i = 0; i < 4; i++) p[i] = (uint8_t)(v >> (8 * i));
}

/* A file state must be a synchronized bsnes state of exactly our size. bsnes trusts the blob's
 * synchronize flag: an unsynchronized header sized like the in-process state would make it copy
 * thread stacks from past the end of the buffer over the live coroutines. */
static void test_crafted_state_headers_are_refused(void) {
  CHECK(sd_core_load(smp_rom_path, save_dir));
  for (int frame = 0; frame < 10; frame++) run_frame(frame);
  size_t size = sd_core_state_size();
  size_t core = size - sd_pad_state_size();
  size_t fast = sd_bsnes_fast_state_size();
  uint8_t *good = malloc(size);
  uint8_t *bad = malloc(size);
  CHECK(good && bad);
  if (good && bad) {
    CHECK(sd_core_state_save(good, size));
    CHECK(fast != core);

    memcpy(bad, good, size); /* unsynchronized, sized like the in-process state */
    put_u32le(bad + 4, (uint32_t)fast);
    bad[536] = 0;
    CHECK(!sd_core_state_load(bad, size));
    CHECK(!sd_core_state_load(bad, core));

    memcpy(bad, good, size); /* unsynchronized flag alone */
    bad[536] = 0;
    CHECK(!sd_core_state_load(bad, size));

    memcpy(bad, good, size); /* wrong signature */
    bad[0] ^= 0xFF;
    CHECK(!sd_core_state_load(bad, size));

    memcpy(bad, good, size); /* wrong size field */
    put_u32le(bad + 4, (uint32_t)core + 1);
    CHECK(!sd_core_state_load(bad, size));

    CHECK(sd_core_state_load(good, size)); /* still loads real states afterwards */
    run_frame(10);
  }
  free(good);
  free(bad);
  sd_core_unload();
}

int main(int argc, char **argv) {
  if (argc < 2) {
    fprintf(stderr, "usage: test_savestate <tmpdir>\n");
    return 2;
  }
  mkdir(argv[1], 0755);
  snprintf(smp_rom_path, sizeof smp_rom_path, "%s/handshake.sfc", argv[1]);
  snprintf(pad_rom_path, sizeof pad_rom_path, "%s/handshake-pad.sfc", argv[1]);
  snprintf(save_dir, sizeof save_dir, "%s/saves-handshake", argv[1]);
  if (!sd_build_test_handshake_rom(smp_rom_path, false) ||
      !sd_build_test_handshake_rom(pad_rom_path, true)) {
    fprintf(stderr, "could not write test ROMs in %s\n", argv[1]);
    return 1;
  }

  test_state_size_includes_pad_trailer_and_legacy_states_load();
  test_crafted_state_headers_are_refused();
  test_cpu_smp_handshake_survives_save_load_every_frame();
  test_manual_pad_read_survives_save_load_every_frame();
  TEST_EXIT("savestate");
}
