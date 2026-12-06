#include "resampler.h"
#include "test.h"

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

int main(void) {
  test_equal_rates_pass_through();
  test_upsample_interpolates_and_continues();
  test_downsample_halves_count();
  test_respects_capacity();
  test_rate_change_applies();
  TEST_EXIT("resampler");
}
