#include "host.h"

#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>

#include "bsnes_libretro.h"
#include "libretro.h"
#include "resampler.h"

#ifdef __ANDROID__
#include <android/log.h>
#endif

#define SD_CORE_RATE 48000.0
#define SD_RING_FRAMES 16384
#define SD_CHUNK_FRAMES 2048
#define SD_RESAMPLED_MAX 8192
#define SD_MIN_ROM_BYTES 0x8000L

static bool g_inited;
static bool g_loaded;
static uint32_t g_buttons;
static char g_save_dir[1024];
static double g_fps;
static double g_out_rate = SD_CORE_RATE;
static size_t g_state_size;

static uint32_t *g_video;
static size_t g_video_cap; /* pixels */
static int g_video_w;
static int g_video_h;

static sd_resampler g_rs;
static int16_t g_ring[SD_RING_FRAMES * 2];
static size_t g_ring_read; /* monotonically increasing frame counters */
static size_t g_ring_write;

static void log_cb(enum retro_log_level level, const char *fmt, ...) {
  va_list args;
  va_start(args, fmt);
#ifdef __ANDROID__
  int prio = level == RETRO_LOG_ERROR  ? ANDROID_LOG_ERROR
             : level == RETRO_LOG_WARN ? ANDROID_LOG_WARN
                                       : ANDROID_LOG_INFO;
  __android_log_vprint(prio, "bsnes", fmt, args);
#else
  if (level >= RETRO_LOG_WARN) vfprintf(stderr, fmt, args);
#endif
  va_end(args);
}

static bool env_cb(unsigned cmd, void *data) {
  switch (cmd) {
  case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
    return *(const enum retro_pixel_format *)data == RETRO_PIXEL_FORMAT_XRGB8888;
  case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
    *(const char **)data = g_save_dir;
    return true;
  case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
    /* Not answered: bsnes asks only to find the Super Game Boy BIOS for .gb/.gbc paths (which
     * sd_core_load refuses). Coprocessor firmware comes from the ROM image or HLE, so nothing
     * should ever be looked up in the per-game save folder. */
    return false;
  case RETRO_ENVIRONMENT_GET_LOG_INTERFACE:
    ((struct retro_log_callback *)data)->log = log_cb;
    return true;
  case RETRO_ENVIRONMENT_GET_FASTFORWARDING:
    *(bool *)data = false;
    return true;
  default:
    return false;
  }
}

static void video_cb(const void *data, unsigned width, unsigned height, size_t pitch) {
  if (!data) return; /* duplicate frame: keep the last one */
  size_t pixels = (size_t)width * height;
  if (pixels > g_video_cap) {
    uint32_t *grown = realloc(g_video, pixels * sizeof(uint32_t));
    if (!grown) return;
    g_video = grown;
    g_video_cap = pixels;
  }
  const uint8_t *src = data;
  for (unsigned y = 0; y < height; y++) {
    memcpy(&g_video[(size_t)y * width], src + (size_t)y * pitch, (size_t)width * 4);
  }
  g_video_w = (int)width;
  g_video_h = (int)height;
}

static void ring_push(const int16_t *frames, size_t n) {
  for (size_t i = 0; i < n; i++) {
    if (g_ring_write - g_ring_read == SD_RING_FRAMES) g_ring_read++; /* drop oldest */
    size_t at = g_ring_write % SD_RING_FRAMES;
    g_ring[at * 2] = frames[i * 2];
    g_ring[at * 2 + 1] = frames[i * 2 + 1];
    g_ring_write++;
  }
}

static size_t audio_batch_cb(const int16_t *data, size_t frames) {
  static int16_t resampled[SD_RESAMPLED_MAX * 2];
  size_t done = 0;
  while (done < frames) {
    size_t chunk = frames - done < SD_CHUNK_FRAMES ? frames - done : SD_CHUNK_FRAMES;
    size_t n = sd_resampler_process(&g_rs, data + done * 2, chunk, resampled, SD_RESAMPLED_MAX);
    ring_push(resampled, n);
    done += chunk;
  }
  return frames;
}

static void audio_sample_cb(int16_t left, int16_t right) {
  const int16_t frame[2] = {left, right};
  audio_batch_cb(frame, 1);
}

static void input_poll_cb(void) {}

static int16_t input_state_cb(unsigned port, unsigned device, unsigned index, unsigned id) {
  (void)index;
  if (port != 0 || device != RETRO_DEVICE_JOYPAD) return 0;
  if (id == RETRO_DEVICE_ID_JOYPAD_MASK) return (int16_t)(g_buttons & 0xFFF);
  return (int16_t)((g_buttons >> id) & 1u);
}

static bool readable_rom(const char *path) {
  FILE *f = fopen(path, "rb");
  if (!f) return false;
  bool ok = fseek(f, 0, SEEK_END) == 0 && ftell(f) >= SD_MIN_ROM_BYTES;
  fclose(f);
  return ok;
}

static bool ends_with(const char *s, const char *suffix) {
  size_t n = strlen(s), m = strlen(suffix);
  return n >= m && strcmp(s + n - m, suffix) == 0;
}

/* bsnes's retro_load_game takes these (case-sensitive) suffixes as Super Game Boy loads and
 * then reads the system directory, which env_cb leaves unanswered. */
static bool game_boy_path(const char *path) {
  return ends_with(path, ".gb") || ends_with(path, ".gbc");
}

static bool ensure_dir(const char *path) {
  struct stat st;
  if (stat(path, &st) == 0) return S_ISDIR(st.st_mode);
  return mkdir(path, 0755) == 0;
}

bool sd_core_load(const char *rom_path, const char *save_dir) {
  if (g_loaded) sd_core_unload();
  if (game_boy_path(rom_path) || !readable_rom(rom_path)) return false;
  if (strlen(save_dir) >= sizeof g_save_dir) return false;
  if (!ensure_dir(save_dir)) return false;
  snprintf(g_save_dir, sizeof g_save_dir, "%s", save_dir);

  /* Initialise once per process: the simplest lifecycle, and retro_set_environment registers
   * bsnes's environment info (controllers, options) only once. */
  if (!g_inited) {
    retro_set_environment(env_cb);
    retro_set_video_refresh(video_cb);
    retro_set_audio_sample(audio_sample_cb);
    retro_set_audio_sample_batch(audio_batch_cb);
    retro_set_input_poll(input_poll_cb);
    retro_set_input_state(input_state_cb);
    retro_init();
    g_inited = true;
  }

  struct retro_game_info info = {.path = rom_path, .data = NULL, .size = 0, .meta = NULL};
  sd_bsnes_before_load();
  if (!retro_load_game(&info)) return false;
  sd_bsnes_after_load();

  struct retro_system_av_info av;
  retro_get_system_av_info(&av);
  g_fps = av.timing.fps;
  /* retro_serialize_size() runs a full serialize, so measure it once per game. */
  g_state_size = retro_serialize_size();
  sd_resampler_init(&g_rs, SD_CORE_RATE, g_out_rate);
  g_ring_read = g_ring_write = 0;
  g_video_w = g_video_h = 0;
  g_buttons = 0;
  g_loaded = true;
  return true;
}

void sd_core_unload(void) {
  if (!g_loaded) return;
  retro_unload_game(); /* bsnes writes <save_dir>/<name>.srm here */
  g_loaded = false;
  g_state_size = 0;
}

bool sd_core_loaded(void) { return g_loaded; }

void sd_core_run_frame(uint32_t buttons) {
  if (!g_loaded) return;
  g_buttons = buttons;
  retro_run();
}

const uint32_t *sd_core_video(int *width, int *height) {
  *width = g_video_w;
  *height = g_video_h;
  return g_video_w > 0 ? g_video : NULL;
}

double sd_core_fps(void) { return g_fps; }

void sd_core_set_output_rate(double rate) {
  if (rate <= 0.0) return;
  g_out_rate = rate;
  sd_resampler_set_rates(&g_rs, SD_CORE_RATE, rate);
}

size_t sd_core_audio_read(int16_t *out, size_t max_frames) {
  size_t n = 0;
  while (n < max_frames && g_ring_read < g_ring_write) {
    size_t at = g_ring_read % SD_RING_FRAMES;
    out[n * 2] = g_ring[at * 2];
    out[n * 2 + 1] = g_ring[at * 2 + 1];
    g_ring_read++;
    n++;
  }
  return n;
}

size_t sd_core_state_size(void) { return g_loaded ? g_state_size : 0; }

/* bsnes's retro_serialize copies exactly `size` bytes out of its own buffer, so always pass
 * the measured size, never the caller's (possibly larger) capacity. */
bool sd_core_state_save(void *buf, size_t size) {
  return g_loaded && g_state_size > 0 && size >= g_state_size && retro_serialize(buf, g_state_size);
}

bool sd_core_state_load(const void *buf, size_t size) {
  return g_loaded && g_state_size > 0 && size == g_state_size && retro_unserialize(buf, size);
}
