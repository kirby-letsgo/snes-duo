#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Linear-interpolating resampler for interleaved stereo int16. The first call keeps its first
 * input frame as history, so output lags input by one frame; later calls are seamless. */
typedef struct {
  double step;      /* input frames advanced per output frame (in_rate / out_rate) */
  double pos;       /* read position; 0 = the previous call's last frame */
  int16_t prev[2];  /* previous call's last frame */
  bool primed;
} sd_resampler;

void sd_resampler_init(sd_resampler *rs, double in_rate, double out_rate);
void sd_resampler_set_rates(sd_resampler *rs, double in_rate, double out_rate);

/* Resamples in_frames frames from `in` into `out` (capacity out_cap frames). Returns frames
 * written. Input that would overflow `out` is dropped. */
size_t sd_resampler_process(sd_resampler *rs, const int16_t *in, size_t in_frames, int16_t *out,
                            size_t out_cap);

#ifdef __cplusplus
}
#endif
