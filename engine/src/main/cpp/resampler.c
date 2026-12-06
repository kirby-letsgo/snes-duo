#include "resampler.h"

#include <math.h>

void sd_resampler_set_rates(sd_resampler *rs, double in_rate, double out_rate) {
  rs->step = in_rate / out_rate;
}

void sd_resampler_init(sd_resampler *rs, double in_rate, double out_rate) {
  rs->pos = 0.0;
  rs->prev[0] = rs->prev[1] = 0;
  rs->primed = false;
  sd_resampler_set_rates(rs, in_rate, out_rate);
}

/* Frame i of the virtual sequence [prev, in[0], in[1], ...]. */
static int16_t frame_at(const sd_resampler *rs, const int16_t *in, size_t i, int ch) {
  if (i == 0) return rs->prev[ch];
  return in[(i - 1) * 2 + ch];
}

size_t sd_resampler_process(sd_resampler *rs, const int16_t *in, size_t in_frames, int16_t *out,
                            size_t out_cap) {
  if (in_frames == 0) return 0;
  if (!rs->primed) {
    rs->prev[0] = in[0];
    rs->prev[1] = in[1];
    rs->pos = 1.0;
    rs->primed = true;
  }
  size_t n = 0;
  while (rs->pos < (double)in_frames && n < out_cap) {
    size_t i = (size_t)rs->pos;
    double f = rs->pos - (double)i;
    for (int ch = 0; ch < 2; ch++) {
      double a = frame_at(rs, in, i, ch);
      double b = frame_at(rs, in, i + 1, ch);
      out[n * 2 + ch] = (int16_t)lrint(a + (b - a) * f);
    }
    n++;
    rs->pos += rs->step;
  }
  rs->pos -= (double)in_frames;
  if (rs->pos < 0.0) rs->pos = 0.0;
  rs->prev[0] = in[(in_frames - 1) * 2];
  rs->prev[1] = in[(in_frames - 1) * 2 + 1];
  return n;
}
