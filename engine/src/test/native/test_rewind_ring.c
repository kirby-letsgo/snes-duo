/* sd_rewind on synthetic states: delta codec round trip, order, eviction under the budget, the
 * arena wrapping with variable chunk sizes, and history that can't fit. No emulator involved. */
#include "rewind.h"
#include "test.h"

#include <stdint.h>
#include <stdlib.h>
#include <string.h>

int sd_test_failures = 0;

#define STATE 4096

static uint32_t rng = 1;
static uint32_t next_random(void) {
  rng = rng * 1664525u + 1013904223u; /* LCG: deterministic across platforms */
  return rng >> 8;
}

/* State number k: a fixed random base with `changes` bytes changed per step (k * 7 + i based),
 * so each delta from the previous state is small and compressible. */
static void make_state(uint8_t *out, int k, int changes) {
  static uint8_t base[STATE];
  static bool init;
  if (!init) {
    for (size_t i = 0; i < STATE; i++) base[i] = (uint8_t)next_random();
    init = true;
  }
  memcpy(out, base, STATE);
  for (int step = 1; step <= k; step++) {
    for (int i = 0; i < changes; i++) out[(size_t)(step * 131 + i * 17) % STATE] ^= (uint8_t)step;
  }
}

/* Incompressible: fresh random bytes. */
static void random_state(uint8_t *out) {
  for (size_t i = 0; i < STATE; i++) out[i] = (uint8_t)next_random();
}

static void test_create_rejects_zero_sizes(void) {
  CHECK(sd_rewind_create(0, 1024) == NULL);
  CHECK(sd_rewind_create(STATE, 0) == NULL);
}

static void test_empty_ring(void) {
  sd_rewind *r = sd_rewind_create(STATE, 64 * 1024);
  uint8_t out[STATE];
  CHECK(r != NULL);
  CHECK(sd_rewind_count(r) == 0);
  CHECK(!sd_rewind_pop(r, out));
  CHECK(!sd_rewind_peek(r, out));
  sd_rewind_destroy(r);
}

/* Pops return every pushed state, newest first, byte for byte. */
static void test_round_trip_newest_first(void) {
  sd_rewind *r = sd_rewind_create(STATE, 1024 * 1024);
  static uint8_t state[STATE];
  static uint8_t out[STATE];
  for (int k = 0; k < 50; k++) {
    make_state(state, k, 8);
    sd_rewind_push(r, state);
  }
  CHECK(sd_rewind_count(r) == 50);
  CHECK(sd_rewind_peek(r, out));
  make_state(state, 49, 8);
  CHECK(memcmp(out, state, STATE) == 0);
  CHECK(sd_rewind_count(r) == 50); /* peek keeps it */
  for (int k = 49; k >= 0; k--) {
    CHECK(sd_rewind_pop(r, out));
    make_state(state, k, 8);
    CHECK(memcmp(out, state, STATE) == 0);
  }
  CHECK(sd_rewind_count(r) == 0);
  CHECK(sd_rewind_used(r) == 0);
  sd_rewind_destroy(r);
}

/* Small deltas compress: 50 snapshots of a 4 KiB state use far less than 50 * 4 KiB. */
static void test_deltas_are_compressed(void) {
  sd_rewind *r = sd_rewind_create(STATE, 1024 * 1024);
  static uint8_t state[STATE];
  for (int k = 0; k < 50; k++) {
    make_state(state, k, 8);
    sd_rewind_push(r, state);
  }
  CHECK(sd_rewind_used(r) < 49 * STATE / 8);
  sd_rewind_destroy(r);
}

/* Over budget the oldest snapshots go; what stays is the newest ones, in order, and the arena
 * never holds more than the budget. */
static void test_eviction_keeps_newest_within_budget(void) {
  const size_t budget = 2048;
  sd_rewind *r = sd_rewind_create(STATE, budget);
  static uint8_t state[STATE];
  static uint8_t out[STATE];
  const int pushed = 400;
  for (int k = 0; k < pushed; k++) {
    make_state(state, k, 64);
    sd_rewind_push(r, state);
    CHECK(sd_rewind_used(r) <= budget);
  }
  size_t count = sd_rewind_count(r);
  CHECK(count > 1);
  CHECK(count < (size_t)pushed);
  for (size_t i = 0; i < count; i++) {
    CHECK(sd_rewind_pop(r, out));
    make_state(state, pushed - 1 - (int)i, 64);
    CHECK(memcmp(out, state, STATE) == 0);
  }
  CHECK(!sd_rewind_pop(r, out));
  sd_rewind_destroy(r);
}

/* Random-sized deltas (some incompressible) wrap the arena many times; a model of the expected
 * contents agrees after every operation, including pushes after pops. */
static void test_wrapping_with_mixed_sizes_matches_model(void) {
  const size_t budget = 3 * STATE;
  sd_rewind *r = sd_rewind_create(STATE, budget);
  /* Model, newest last. The smallest delta (all zeros) packs to ~32 bytes, so the ring never holds
   * more than budget / 32 = 384 snapshots: the model can't overflow. */
  static uint8_t history[512][STATE];
  static uint8_t out[STATE];
  size_t held = 0;
  for (int op = 0; op < 3000; op++) {
    if (held > 0 && next_random() % 4 == 0) {
      CHECK(sd_rewind_pop(r, out));
      CHECK(memcmp(out, history[held - 1], STATE) == 0);
      held--;
    } else {
      static uint8_t state[STATE];
      if (next_random() % 8 == 0) {
        random_state(state);
      } else {
        memcpy(state, held ? history[held - 1] : history[0], STATE);
        int changes = (int)(next_random() % 600);
        for (int i = 0; i < changes; i++) state[next_random() % STATE] = (uint8_t)next_random();
      }
      sd_rewind_push(r, state);
      CHECK(held < 512);
      if (held == 512) break;
      memcpy(history[held++], state, STATE);
      /* The ring may hold fewer than the model (evictions); drop the model's oldest to match. */
      size_t count = sd_rewind_count(r);
      CHECK(count <= held);
      if (count < held) {
        memmove(history[0], history[held - count], count * (size_t)STATE);
        held = count;
      }
    }
    CHECK(sd_rewind_used(r) <= budget);
  }
  sd_rewind_destroy(r);
}

/* A delta bigger than the whole budget can't be kept: history restarts at the new state. */
static void test_delta_larger_than_budget_keeps_only_newest(void) {
  sd_rewind *r = sd_rewind_create(STATE, 512);
  static uint8_t a[STATE];
  static uint8_t b[STATE];
  static uint8_t out[STATE];
  random_state(a);
  random_state(b);
  sd_rewind_push(r, a);
  sd_rewind_push(r, b);
  CHECK(sd_rewind_count(r) == 1);
  CHECK(sd_rewind_pop(r, out));
  CHECK(memcmp(out, b, STATE) == 0);
  sd_rewind_destroy(r);
}

static void test_clear_empties(void) {
  sd_rewind *r = sd_rewind_create(STATE, 64 * 1024);
  static uint8_t state[STATE];
  static uint8_t out[STATE];
  for (int k = 0; k < 5; k++) {
    make_state(state, k, 8);
    sd_rewind_push(r, state);
  }
  sd_rewind_clear(r);
  CHECK(sd_rewind_count(r) == 0);
  CHECK(sd_rewind_used(r) == 0);
  CHECK(!sd_rewind_pop(r, out));
  make_state(state, 7, 8); /* usable again after clearing */
  sd_rewind_push(r, state);
  CHECK(sd_rewind_pop(r, out));
  CHECK(memcmp(out, state, STATE) == 0);
  sd_rewind_destroy(r);
}

/* More snapshots than the initial chunk index holds (it grows). */
static void test_many_small_snapshots(void) {
  sd_rewind *r = sd_rewind_create(STATE, 4 * 1024 * 1024);
  static uint8_t state[STATE];
  static uint8_t out[STATE];
  for (int k = 0; k < 1000; k++) {
    memset(state, 0, STATE);
    memcpy(state, &k, sizeof k);
    sd_rewind_push(r, state);
  }
  CHECK(sd_rewind_count(r) == 1000);
  for (int k = 999; k >= 0; k--) {
    int got = -1;
    CHECK(sd_rewind_pop(r, out));
    memcpy(&got, out, sizeof got);
    CHECK(got == k);
  }
  sd_rewind_destroy(r);
}

/* A snapshot pushed in two pieces (split anywhere, including at either end) round-trips like a
 * whole one. */
static void test_push_parts_matches_push(void) {
  static uint8_t state[STATE];
  static uint8_t pad[STATE];
  static uint8_t out[STATE];
  const size_t splits[] = {0, 1, 7, STATE / 2, STATE - 12, STATE};
  for (size_t s = 0; s < sizeof splits / sizeof splits[0]; s++) {
    size_t split = splits[s];
    sd_rewind *r = sd_rewind_create(STATE, 1024 * 1024);
    CHECK(r != NULL);
    for (int k = 0; k < 10; k++) {
      make_state(state, k, 8);
      memcpy(pad, state + split, STATE - split); /* the second piece lives elsewhere */
      sd_rewind_push_parts(r, state, split, pad);
    }
    CHECK(sd_rewind_count(r) == 10);
    for (int k = 9; k >= 0; k--) {
      CHECK(sd_rewind_pop(r, out));
      make_state(state, k, 8);
      CHECK(memcmp(out, state, STATE) == 0);
    }
    sd_rewind_push_parts(r, state, STATE + 1, pad); /* too long: ignored */
    CHECK(sd_rewind_count(r) == 0);
    sd_rewind_destroy(r);
  }
}

int main(void) {
  test_create_rejects_zero_sizes();
  test_empty_ring();
  test_round_trip_newest_first();
  test_deltas_are_compressed();
  test_eviction_keeps_newest_within_budget();
  test_wrapping_with_mixed_sizes_matches_model();
  test_delta_larger_than_budget_keeps_only_newest();
  test_clear_empties();
  test_many_small_snapshots();
  test_push_parts_matches_push();
  TEST_EXIT("rewind_ring");
}
