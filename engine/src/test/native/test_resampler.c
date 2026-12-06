#include "resampler.h"
#include "test.h"

#include <stdlib.h>

int sd_test_failures = 0;

static void test_equal_rates_pass_through(void) {
  sd_resampler rs;
  sd_resampler_init(&rs, 48000, 48000);
  const int16_t in1[8] = {1, -1, 2, -2, 3, -3, 4, -4};
  int16_t out[16] = {0};
  size_t n = sd_resampler_process(&rs, in1, 4, out, 8);
  CHECK(n == 3); /* one frame held back as history */
  for (int i = 0; i < 6; i++) CHECK(out[i] == in1[i]);

  const int16_t in2[8] = {5, -5, 6, -6, 7, -7, 8, -8};
  n = sd_resampler_process(&rs, in2, 4, out, 8);
  CHECK(n == 4);
  CHECK(out[0] == 4 && out[1] == -4); /* the held frame comes out first, once */
  CHECK(out[2] == 5 && out[3] == -5);
  CHECK(out[6] == 7 && out[7] == -7);
}

static void test_upsample_interpolates_and_continues(void) {
  sd_resampler rs;
  sd_resampler_init(&rs, 24000, 48000);
  const int16_t in1[4] = {0, 0, 100, 100};
  int16_t out[8] = {0};
  size_t n = sd_resampler_process(&rs, in1, 2, out, 4);
  CHECK(n == 2);
  CHECK(out[0] == 0);
  CHECK(out[2] == 50 && out[3] == 50);

  const int16_t in2[2] = {200, 200};
  n = sd_resampler_process(&rs, in2, 1, out, 4);
  CHECK(n == 2);
  CHECK(out[0] == 100);
  CHECK(out[2] == 150);
}

static void test_downsample_halves_count(void) {
  sd_resampler rs;
  sd_resampler_init(&rs, 48000, 24000);
  int16_t in[200];
  for (int i = 0; i < 100; i++) in[i * 2] = in[i * 2 + 1] = (int16_t)i;
  int16_t out[200];
  CHECK(sd_resampler_process(&rs, in, 100, out, 100) == 50);
}

static void test_respects_capacity(void) {
  sd_resampler rs;
  sd_resampler_init(&rs, 48000, 48000);
  const int16_t in[10] = {1, 1, 2, 2, 3, 3, 4, 4, 5, 5};
  int16_t out[4];
  CHECK(sd_resampler_process(&rs, in, 5, out, 2) == 2);
}

static void test_rate_change_applies(void) {
  sd_resampler rs;
  sd_resampler_init(&rs, 48000, 48000);
  sd_resampler_set_rates(&rs, 48000, 96000);
  int16_t in[20] = {0};
  int16_t out[64];
  size_t n = sd_resampler_process(&rs, in, 10, out, 32);
  CHECK(n >= 18 && n <= 20);
}

/* Feeding the same input in uneven chunks gives the same output as one call. */
static void test_chunked_input_matches_one_call(void) {
  enum { FRAMES = 960 };
  static int16_t in[FRAMES * 2];
  static int16_t whole[FRAMES * 2];
  static int16_t chunked[FRAMES * 2];
  for (int i = 0; i < FRAMES; i++) {
    in[i * 2] = (int16_t)(i * 2);
    in[i * 2 + 1] = (int16_t)(-i * 2);
  }
  sd_resampler a;
  sd_resampler_init(&a, 48000, 44100);
  size_t n_whole = sd_resampler_process(&a, in, FRAMES, whole, FRAMES);

  sd_resampler b;
  sd_resampler_init(&b, 48000, 44100);
  static const size_t chunks[] = {1, 7, 100, 333, 19, 500}; /* sums to FRAMES */
  size_t at = 0;
  size_t n_chunked = 0;
  for (size_t c = 0; c < sizeof chunks / sizeof chunks[0]; c++) {
    n_chunked += sd_resampler_process(&b, in + at * 2, chunks[c], chunked + n_chunked * 2,
                                      FRAMES - n_chunked);
    at += chunks[c];
  }
  CHECK(at == FRAMES);
  CHECK(n_whole > 800);
  CHECK(n_chunked == n_whole);
  int worst = 0;
  for (size_t i = 0; i < n_whole * 2 && i < n_chunked * 2; i++) {
    int d = abs(whole[i] - chunked[i]);
    if (d > worst) worst = d;
  }
  CHECK(worst <= 1); /* rounding of the fractional position may differ by one LSB */
}

/* When the output is full the rest of the input is dropped, and the next call carries on from the
 * last input frame without a jump back or a negative position. */
static void test_truncated_call_then_continue(void) {
  sd_resampler rs;
  sd_resampler_init(&rs, 48000, 48000);
  const int16_t in1[10] = {1, 1, 2, 2, 3, 3, 4, 4, 5, 5};
  int16_t out[8] = {0};
  CHECK(sd_resampler_process(&rs, in1, 5, out, 2) == 2);
  CHECK(out[0] == 1 && out[2] == 2);
  const int16_t in2[4] = {6, 6, 7, 7};
  CHECK(sd_resampler_process(&rs, in2, 2, out, 4) == 2);
  CHECK(out[0] == 5 && out[2] == 6); /* frames 3 and 4 were dropped; 5 is the held frame */
  CHECK(rs.pos >= 0.0 && rs.pos < 1.0);
}

int main(void) {
  test_equal_rates_pass_through();
  test_upsample_interpolates_and_continues();
  test_downsample_halves_count();
  test_respects_capacity();
  test_rate_change_applies();
  test_chunked_input_matches_one_call();
  test_truncated_call_then_continue();
  TEST_EXIT("resampler");
}
