/* Optional ROM-backed smoke test for the bundled packs. For every pack whose game ROM is extracted
 * in the ROM folder (matched by headerless CRC32), it boots the game BOOTS times, taps START every
 * 240 frames for 1800 frames, and ticks the pack's script against the real memory every 6 frames
 * from frame 1. Every tick must succeed and report a non-empty "screen"; up to frame 120 (logos,
 * before any file is loaded) "ready" must be false; and whenever "ready" is false the script must
 * not switch pages (no ui.navigate / ui.back). WRAM starts as power-on noise, so the boots differ
 * only in that fill: boot 0 pins it to zeros ("None", deterministic), the next ones use the app's
 * seeded pattern ("Low", a new seed each boot) and the last random bytes ("High"). A "ready" during
 * the logos means the pack mistook noise for a loaded game. ROMs never go in the repo and CI has
 * none:
 *   cd app/roms && unzip -n '*.zip'   (the .sfc files are gitignored)
 * Exits 77 (ctest: skipped) when no ROM for any pack is there. */
#include <dirent.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <sys/stat.h>

#include "bsnes_libretro.h"
#include "host.h"
#include "pack_fixture.h"
#include "snes_bridge.h"

int sd_test_failures = 0;

#define SMOKE_FRAMES 1800
#define TICK_EVERY 6
#define BOOTS 8

/* Local stress knobs: SD_SMOKE_BOOTS (e.g. 64), SD_SMOKE_FRAMES (e.g. 240, the logos only) and
 * SD_SMOKE_ENTROPY ("Low" or "High": the fill for every boot after boot 0) override the defaults;
 * ctest uses the defaults. */
static int boots = BOOTS;
static int frames = SMOKE_FRAMES;
static const char *forced_entropy = NULL;

static int env_int(const char *name, int fallback) {
  const char *v = getenv(name);
  long n = v ? strtol(v, NULL, 10) : 0;
  return n > 0 && n < 100000 ? (int)n : fallback;
}

/* The power-on fill for each boot (see the top comment). */
static const char *entropy_for(int boot) {
  if (boot == 0) return "None";
  if (forced_entropy) return forced_entropy;
  return boot == boots - 1 ? "High" : "Low";
}

struct rom_case {
  const char *pack;
  uint32_t crc32;
  int cart_map;
};

static const struct rom_case CASES[] = {
    {"zelda-alttp", 0x777AAC2Fu, SD_CART_LOROM},
    {"chrono-trigger", 0x2D206BF7u, SD_CART_HIROM},
    {"super-metroid", 0xD63ED5F8u, SD_CART_LOROM},
    {"super-mario-world", 0xB19ED489u, SD_CART_LOROM},
    {"super-castlevania-4", 0xB64FFB12u, SD_CART_LOROM},
    {"super-mario-kart", 0xCD80DB86u, SD_CART_HIROM},
    {"super-mario-rpg", 0x1B8A0625u, SD_CART_SA1},
    {"yoshis-island", 0xCF98DDAAu, SD_CART_SUPERFX},
    /* Pack tasks add one row each, above this line. */
    {NULL, 0, 0},
};

static uint32_t crc32_of(const uint8_t *p, size_t n) {
  uint32_t c = 0xFFFFFFFFu;
  for (size_t i = 0; i < n; i++) {
    c ^= p[i];
    for (int k = 0; k < 8; k++) c = (c >> 1) ^ (0xEDB88320u & (0u - (c & 1u)));
  }
  return ~c;
}

static bool is_rom_name(const char *name) {
  size_t n = strlen(name);
  return n > 4 && (strcasecmp(name + n - 4, ".sfc") == 0 || strcasecmp(name + n - 4, ".smc") == 0);
}

/* The path of the ROM in [dir] with headerless CRC32 [crc] into [out], or false. */
static bool find_rom(const char *dir, uint32_t crc, char *out, size_t size) {
  DIR *d = opendir(dir);
  if (!d) return false;
  bool found = false;
  struct dirent *e;
  while (!found && (e = readdir(d)) != NULL) {
    if (!is_rom_name(e->d_name)) continue;
    snprintf(out, size, "%s/%s", dir, e->d_name);
    size_t n = 0;
    char *data = pf_read_file(out, &n);
    if (!data) continue;
    size_t skip = (n & 0x7FFFu) == 512u ? 512u : 0u; /* copier header, bsnes's rule */
    found = n > skip && crc32_of((const uint8_t *)data + skip, n - skip) == crc;
    free(data);
  }
  closedir(d);
  return found;
}

/* One tick's checks; false when the run can't go on. */
static bool check_tick(const char *pack, int boot, int frame, const char *json) {
  char screen[64];
  if (!json || !pf_json_get(json, "screen", screen, sizeof(screen)) || screen[0] == '\0') {
    fprintf(stderr, "%s boot %d frame %d: %s\n", pack, boot, frame,
            json ? json : sd_script_last_error());
    sd_test_failures++;
    return false;
  }
  char ready[8];
  bool is_ready = pf_json_get(json, "ready", ready, sizeof(ready)) && strcmp(ready, "true") == 0;
  if (frame <= 120 && is_ready) {
    fprintf(stderr, "%s boot %d frame %d: ready before a game is loaded: %s\n", pack, boot, frame,
            json);
    sd_test_failures++;
  }
  char nav[64];
  if (!is_ready && (pf_json_get(json, "ui.navigate", nav, sizeof(nav)) ||
                    pf_json_get(json, "ui.back", nav, sizeof(nav)))) {
    fprintf(stderr, "%s boot %d frame %d: page switch while not ready: %s\n", pack, boot, frame,
            json);
    sd_test_failures++;
  }
  if (boot == 0 && frame % 600 == 1) printf("  frame %d: screen=%s\n", frame, screen);
  return true;
}

static void run_boot(const struct rom_case *c, int boot, const char *packs, const char *rom,
                     const char *tmp) {
  sd_bsnes_test_entropy(entropy_for(boot));
  if (!sd_core_load(rom, tmp)) {
    fprintf(stderr, "%s boot %d: core load failed\n", c->pack, boot);
    sd_test_failures++;
    return;
  }
  char dir[1024];
  char path[1100];
  snprintf(dir, sizeof(dir), "%s/%s", packs, c->pack);
  snprintf(path, sizeof(path), "%s/main.lua", dir);
  size_t size = 0;
  char *source = pf_read_file(path, &size);
  sd_script_set_memory(sd_mem, c->cart_map);
  bool loaded = source && sd_script_load_buffer(source, size, dir);
  free(source);
  if (!loaded) {
    fprintf(stderr, "%s: script load failed: %s\n", c->pack, sd_script_last_error());
    sd_test_failures++;
    sd_core_unload();
    return;
  }
  int16_t audio[4096];
  for (int frame = 1; frame <= frames; frame++) {
    sd_core_run_frame(frame % 240 < 6 ? SD_BTN_START : 0);
    while (sd_core_audio_read(audio, 2048) > 0) {
    }
    if ((frame - 1) % TICK_EVERY != 0) continue;
    char *json = sd_script_tick(frame);
    bool go_on = check_tick(c->pack, boot, frame, json);
    free(json);
    if (!go_on) break;
  }
  sd_script_unload();
  sd_core_unload();
}

static void run_case(const struct rom_case *c, const char *packs, const char *rom,
                     const char *tmp) {
  printf("%s: %s\n", c->pack, rom);
  int before = sd_test_failures;
  for (int boot = 0; boot < boots; boot++) run_boot(c, boot, packs, rom, tmp);
  printf("  %d boots, %s\n", boots, sd_test_failures == before ? "ok" : "FAILED");
  sd_bsnes_test_entropy(NULL);
}

int main(int argc, char **argv) {
  if (argc < 4) {
    fprintf(stderr, "usage: test_pack_rom_smoke <packs dir> <rom dir> <tmp dir> [pack id]\n");
    return 2;
  }
  mkdir(argv[3], 0755);
  boots = env_int("SD_SMOKE_BOOTS", BOOTS);
  frames = env_int("SD_SMOKE_FRAMES", SMOKE_FRAMES);
  const char *entropy = getenv("SD_SMOKE_ENTROPY");
  if (entropy && (strcmp(entropy, "Low") == 0 || strcmp(entropy, "High") == 0))
    forced_entropy = entropy;
  int ran = 0;
  const char *only = argc > 4 ? argv[4] : NULL; /* run one pack while working on it */
  for (const struct rom_case *c = CASES; c->pack; c++) {
    if (only && strcmp(only, c->pack) != 0) continue;
    char rom[1400];
    if (!find_rom(argv[2], c->crc32, rom, sizeof(rom))) {
      printf("%s: no ROM with CRC32 %08X, skipped\n", c->pack, (unsigned)c->crc32);
      continue;
    }
    run_case(c, argv[1], rom, argv[3]);
    ran++;
  }
  if (ran == 0) {
    printf("pack_rom_smoke: no ROMs found in %s, skipped\n", argv[2]);
    return 77;
  }
  TEST_EXIT("pack_rom_smoke");
}
