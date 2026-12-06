#include "bsnes_libretro.h"
#include "host.h"
#include "libretro.h"
#include "rom_builder.h"
#include "snes_bridge.h"
#include "test.h"

#include <dirent.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

int sd_test_failures = 0;

static char rom_path[1024];
static char save_dir[1024];
static char srm_path[1100];
static char pending_dir[1100];
static char pal_rom_path[1024];
static char pal_save_dir[1024];
static char sa1_rom_path[1024];
static char sa1_srm_path[1100];
static char gsu_rom_path[1024];
static char gsu_srm_path[1100];
static char nosave_rom_path[1024];
static char nosave_dir[1024];

/* Byte at `offset` of the file at `path`, or -1. */
static int file_byte(const char *path, long offset) {
  FILE *f = fopen(path, "rb");
  if (!f) return -1;
  int c = fseek(f, offset, SEEK_SET) == 0 ? fgetc(f) : -1;
  fclose(f);
  return c;
}

/* Size of the file at `path`, or -1 when it doesn't exist. */
static long file_size(const char *path) {
  struct stat st;
  return stat(path, &st) == 0 ? (long)st.st_size : -1;
}

/* Regular files directly inside `path` (0 when it doesn't exist). */
static int count_files(const char *path) {
  DIR *dir = opendir(path);
  if (!dir) return 0;
  int n = 0;
  struct dirent *entry;
  while ((entry = readdir(dir)) != NULL) {
    char child[1400];
    struct stat st;
    snprintf(child, sizeof child, "%s/%s", path, entry->d_name);
    if (stat(child, &st) == 0 && S_ISREG(st.st_mode)) n++;
  }
  closedir(dir);
  return n;
}

/* Reads up to `cap` bytes of the file at `path` into buf; returns the byte count or -1. */
static long read_all(const char *path, uint8_t *buf, size_t cap) {
  FILE *f = fopen(path, "rb");
  if (!f) return -1;
  size_t n = fread(buf, 1, cap, f);
  fclose(f);
  return (long)n;
}

static ino_t file_inode(const char *path) {
  struct stat st;
  return stat(path, &st) == 0 ? st.st_ino : 0;
}

/* Copies the plain test ROM to `path` as a ROM-only cartridge: no battery RAM. */
static bool write_no_battery_rom(const char *path) {
  static uint8_t rom[0x8000];
  if (read_all(rom_path, rom, sizeof rom) != (long)sizeof rom) return false;
  rom[0x7FD6] = 0x00; /* ROM only */
  rom[0x7FD8] = 0x00; /* no RAM */
  rom[0x7FDC] = 0xFF;
  rom[0x7FDD] = 0xFF;
  rom[0x7FDE] = 0x00;
  rom[0x7FDF] = 0x00;
  uint16_t sum = 0;
  for (size_t i = 0; i < sizeof rom; i++) sum = (uint16_t)(sum + rom[i]);
  uint16_t complement = (uint16_t)~sum;
  rom[0x7FDC] = (uint8_t)(complement & 0xFF);
  rom[0x7FDD] = (uint8_t)(complement >> 8);
  rom[0x7FDE] = (uint8_t)(sum & 0xFF);
  rom[0x7FDF] = (uint8_t)(sum >> 8);
  FILE *f = fopen(path, "wb");
  if (!f) return false;
  bool ok = fwrite(rom, 1, sizeof rom, f) == sizeof rom;
  return fclose(f) == 0 && ok;
}

static void test_missing_rom_fails(void) {
  CHECK(!sd_core_load("/nonexistent/game.sfc", save_dir));
  CHECK(!sd_core_loaded());
  CHECK(!sd_core_sram_flush()); /* nothing loaded */
  CHECK(!sd_core_sram_changed());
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
  size_t mem_size = 0;
  CHECK(sd_mem(SD_MEM_CART_RAM, &mem_size) == sram);
  CHECK(mem_size == 2048);
  mem_size = 1;
  CHECK(sd_mem(SD_MEM_SA1_IRAM, &mem_size) == NULL); /* not an SA-1 cartridge */
  CHECK(mem_size == 0);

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

static void test_sram_flush_is_atomic_and_tracks_changes(void) {
  size_t size = 0;
  uint8_t *sram = sd_sram(&size);
  CHECK(sram != NULL);
  if (!sram) return;
  CHECK(sd_core_sram_changed()); /* the program wrote 0x42; nothing is on disk yet */
  CHECK(file_size(srm_path) == -1);
  CHECK(sd_core_sram_flush());
  CHECK(!sd_core_sram_changed());
  CHECK(file_size(srm_path) == 2048);
  CHECK(file_byte(srm_path, 0) == 0x42);
  CHECK(count_files(pending_dir) == 0); /* everything was renamed into place */

  sram[1] = 0x99;
  CHECK(sd_core_sram_changed());
  ino_t before = file_inode(srm_path);
  CHECK(sd_core_sram_flush());
  CHECK(file_byte(srm_path, 1) == 0x99);
  CHECK(file_inode(srm_path) != before); /* replaced by rename, not rewritten in place */
  CHECK(!sd_core_sram_changed());
}

/* Files left in .pending by a crash are discarded, never promoted over real saves. */
static void test_flush_ignores_stale_pending_files(void) {
  char junk[1200];
  char promoted[1200];
  snprintf(junk, sizeof junk, "%s/junk.srm", pending_dir);
  snprintf(promoted, sizeof promoted, "%s/junk.srm", save_dir);
  mkdir(pending_dir, 0755);
  FILE *f = fopen(junk, "wb");
  CHECK(f != NULL);
  if (f) {
    fputc(1, f);
    fclose(f);
  }
  CHECK(sd_core_sram_flush());
  CHECK(file_size(promoted) == -1);
  CHECK(count_files(pending_dir) == 0);
}

/* bsnes ignores write errors, so a save it couldn't write must not count as written: the flush
 * fails, the old .srm stays byte-identical and the RAM stays dirty so the next flush retries. */
static void test_failed_flush_keeps_previous_save(void) {
  static uint8_t before[4096];
  static uint8_t after[4096];
  long n = read_all(srm_path, before, sizeof before);
  CHECK(n == 2048);
  size_t size = 0;
  uint8_t *sram = sd_sram(&size);
  CHECK(sram != NULL);
  if (!sram || n < 0) return;
  sram[2] = 0x77;
  CHECK(sd_core_sram_changed());

  /* Read-only .pending: bsnes can't create the file (root could, so skip there). */
  mkdir(pending_dir, 0755);
  if (geteuid() != 0) {
    CHECK(chmod(pending_dir, 0555) == 0);
    CHECK(!sd_core_sram_flush());
    CHECK(sd_core_sram_changed());
    CHECK(chmod(pending_dir, 0755) == 0);
    CHECK(read_all(srm_path, after, sizeof after) == n && memcmp(before, after, (size_t)n) == 0);
  }

  /* A file in the way of .pending: a flush must not fall back to writing in place. */
  CHECK(rmdir(pending_dir) == 0);
  FILE *f = fopen(pending_dir, "wb");
  CHECK(f != NULL);
  if (f) fclose(f);
  CHECK(!sd_core_sram_flush());
  CHECK(sd_core_sram_changed());
  CHECK(read_all(srm_path, after, sizeof after) == n && memcmp(before, after, (size_t)n) == 0);
  CHECK(remove(pending_dir) == 0);

  CHECK(sd_core_sram_flush());
  CHECK(!sd_core_sram_changed());
  CHECK(file_byte(srm_path, 2) == 0x77);
}

static void test_state_round_trip_is_deterministic(void) {
  size_t size = sd_core_state_size();
  CHECK(size > 0);
  CHECK(sd_core_state_size() == size);
  /* A larger buffer is fine for saving; loading needs exactly one state. */
  uint8_t *state = calloc(1, size + 16);
  CHECK(state != NULL);
  if (!state) return;
  CHECK(!sd_core_state_save(state, size - 1));
  CHECK(sd_core_state_save(state, size + 16));
  CHECK(!sd_core_state_load(state, size - 1));
  CHECK(!sd_core_state_load(state, size + 1));

  size_t wram_size = 0;
  uint8_t *wram = sd_wram(&wram_size);
  uint8_t *first = malloc(wram_size);
  CHECK(first != NULL);
  if (!first) {
    free(state);
    return;
  }
  for (int i = 0; i < 5; i++) sd_core_run_frame(0);
  memcpy(first, wram, wram_size);
  CHECK(sd_core_state_load(state, size));
  for (int i = 0; i < 5; i++) sd_core_run_frame(0);
  CHECK(memcmp(wram, first, wram_size) == 0);
  free(first);
  free(state);
}

/* Holds buttons for 3 frames: auto-joypad read latches them during vblank. */
static void hold(uint32_t buttons) {
  for (int i = 0; i < 3; i++) sd_core_run_frame(buttons);
}

static void test_input_reaches_the_game(void) {
  size_t wram_size = 0;
  uint8_t *wram = sd_wram(&wram_size);
  hold(SD_BTN_A);
  CHECK(wram[0x12] & 0x80); /* JOY1L bit 7: A */
  CHECK(!(wram[0x13] & 0x80));
  hold(SD_BTN_B);
  CHECK(wram[0x13] & 0x80); /* JOY1H bit 7: B */
  CHECK(!(wram[0x12] & 0x80));
  hold(SD_BTN_START | SD_BTN_LEFT | SD_BTN_R);
  CHECK(wram[0x13] == 0x12); /* Start | Left */
  CHECK(wram[0x12] == 0x10); /* R */
  hold(0);
  CHECK(wram[0x12] == 0);
  CHECK(wram[0x13] == 0);
}

static void test_unload_writes_srm(void) {
  sd_core_unload();
  CHECK(!sd_core_loaded());
  CHECK(file_byte(srm_path, 0) == 0x42);
  CHECK(file_byte(srm_path, 1) == 0x99); /* flushed earlier, kept by the unload write */
  CHECK(file_byte(srm_path, 2) == 0x77);
  CHECK(count_files(pending_dir) == 0);
}

/* After a load, battery RAM matches the .srm bsnes just read, so nothing counts as changed until
 * the game writes something different. */
static void test_reload_matches_disk(void) {
  CHECK(sd_core_load(rom_path, save_dir));
  CHECK(!sd_core_sram_changed());
  sd_core_run_frame(0); /* the program writes 0x42 again: same as on disk */
  CHECK(!sd_core_sram_changed());
  sd_core_unload();
}

/* If .pending can't be used on unload, nothing is written: writing in place could truncate the
 * good save on a full disk, so the previous .srm is kept byte for byte. */
static void test_unload_without_pending_keeps_previous_save(void) {
  static uint8_t before[4096];
  static uint8_t after[4096];
  long n = read_all(srm_path, before, sizeof before);
  CHECK(n == 2048);
  CHECK(sd_core_load(rom_path, save_dir));
  size_t size = 0;
  uint8_t *sram = sd_sram(&size);
  CHECK(sram != NULL);
  if (sram) sram[3] = 0x55;
  CHECK(rmdir(pending_dir) == 0); /* empty after the last write */
  FILE *f = fopen(pending_dir, "wb");
  CHECK(f != NULL);
  if (f) fclose(f);
  sd_core_unload();
  CHECK(!sd_core_loaded());
  CHECK(n > 0 && read_all(srm_path, after, sizeof after) == n &&
        memcmp(before, after, (size_t)n) == 0);
  CHECK(file_size(pending_dir) == 0); /* still the empty file: nothing written into it */
  CHECK(remove(pending_dir) == 0);
}

/* Without battery RAM there is nothing to save or watch: flush is a no-op that succeeds. */
static void test_no_battery_cart(void) {
  CHECK(sd_core_load(nosave_rom_path, nosave_dir));
  sd_core_run_frame(0);
  size_t size = 1;
  CHECK(sd_sram(&size) == NULL);
  CHECK(size == 0);
  CHECK(!sd_core_sram_changed());
  CHECK(sd_core_sram_flush());
  sd_core_unload();
  char pending[1100];
  snprintf(pending, sizeof pending, "%s/.pending", nosave_dir);
  CHECK(file_size(pending) == -1); /* never staged */
  CHECK(count_files(nosave_dir) == 0);
}

static void drain_audio(void) {
  int16_t buf[4096];
  while (sd_core_audio_read(buf, 2048) > 0) {
  }
}

/* A PAL game leaves bsnes's audio batch partly filled past the NTSC flush point; the next NTSC
 * game must still produce audio (and not overrun bsnes's buffer). */
static void test_pal_then_ntsc(void) {
  struct stat st;
  unsigned index = 0, max = 0;
  CHECK(sd_core_load(pal_rom_path, pal_save_dir));
  sd_bsnes_audio_batch(&index, &max);
  CHECK(index == 0);
  CHECK(max == 48000 / 50 * 2); /* PAL flush point, even after an NTSC game */
  CHECK(stat(pal_save_dir, &st) == 0 && S_ISDIR(st.st_mode)); /* created by sd_core_load */
  CHECK(sd_core_fps() > 49.9 && sd_core_fps() < 50.1);
  for (int i = 0; i < 10; i++) sd_core_run_frame(0);
  int16_t buf[4096];
  CHECK(sd_core_audio_read(buf, 2048) > 0);

  sd_bsnes_audio_batch(&index, &max);
  CHECK(index > 0 && index < max); /* a partial batch is pending */

  CHECK(sd_core_load(rom_path, save_dir));
  CHECK(sd_core_fps() > 60.0 && sd_core_fps() < 60.2);
  sd_bsnes_audio_batch(&index, &max);
  CHECK(index == 0);
  CHECK(max == 48000 / 60 * 2);
  drain_audio();
  for (int i = 0; i < 10; i++) sd_core_run_frame(0);
  CHECK(sd_core_audio_read(buf, 2048) > 0);
  sd_core_unload();
}

static void test_output_rate_survives_reload(void) {
  sd_core_set_output_rate(24000.0);
  CHECK(sd_core_load(rom_path, save_dir));
  drain_audio();
  for (int i = 0; i < 30; i++) sd_core_run_frame(0); /* fits the 16384-frame ring */
  int16_t buf[2 * 8192];
  size_t total = 0, n;
  while ((n = sd_core_audio_read(buf, 8192)) > 0) total += n;
  /* 30 frames ~= 0.5 s: ~12000 frames at 24 kHz vs ~24000 at 48 kHz (allow for bsnes's
   * 800-frame batches). */
  CHECK(total > 10000 && total < 14000);
  sd_core_unload();
  sd_core_set_output_rate(48000.0);
}

static void run_frames(int n) {
  for (int i = 0; i < n; i++) sd_core_run_frame(0);
}

static int first_byte(const char *path) {
  FILE *f = fopen(path, "rb");
  if (!f) return -1;
  int c = fgetc(f);
  fclose(f);
  return c;
}

/* SA-1 keeps the cartridge's battery RAM (BW-RAM) and I-RAM inside the coprocessor, not in
 * bsnes's cartridge.ram. */
static void test_sa1_cart_ram_and_iram(void) {
  CHECK(sd_core_load(sa1_rom_path, save_dir));
  run_frames(5);

  size_t size = 0;
  uint8_t *bwram = sd_mem(SD_MEM_CART_RAM, &size);
  CHECK(bwram != NULL);
  CHECK(size == SD_TEST_SA1_BWRAM_SIZE);
  CHECK(bwram != NULL && bwram[0] == 0xA5); /* S-CPU $00:6000 window */
  CHECK(bwram != NULL && bwram[1] == 0xC3); /* S-CPU $40:0001 */
  size_t sram_size = 0;
  CHECK(sd_sram(&sram_size) == bwram);
  CHECK(sram_size == SD_TEST_SA1_BWRAM_SIZE);

  uint8_t *iram = sd_mem(SD_MEM_SA1_IRAM, &size);
  CHECK(iram != NULL);
  CHECK(size == 2048);
  CHECK(iram != NULL && iram[0] == 0x5A); /* S-CPU $00:3000 */

  size_t wram_size = 0;
  uint8_t *wram = sd_wram(&wram_size);
  uint8_t before = wram[0x10];
  run_frames(1);
  CHECK(wram[0x10] != before); /* the S-CPU is still running its loop */

  CHECK(sd_core_sram_changed()); /* change detection covers BW-RAM */
  CHECK(sd_core_sram_flush());
  CHECK(!sd_core_sram_changed());
  CHECK(file_size(sa1_srm_path) == SD_TEST_SA1_BWRAM_SIZE);
  CHECK(first_byte(sa1_srm_path) == 0xA5);

  sd_core_unload();
  CHECK(first_byte(sa1_srm_path) == 0xA5); /* bsnes saves BW-RAM as the battery save */

  /* Nothing is exposed once the game is unloaded. */
  size = 1;
  CHECK(sd_mem(SD_MEM_CART_RAM, &size) == NULL);
  CHECK(size == 0);
  size = 1;
  CHECK(sd_mem(SD_MEM_SA1_IRAM, &size) == NULL);
  CHECK(size == 0);
}

static void test_superfx_cart_ram(void) {
  CHECK(sd_core_load(gsu_rom_path, save_dir));
  run_frames(5);

  size_t size = 0;
  uint8_t *ram = sd_mem(SD_MEM_CART_RAM, &size);
  CHECK(ram != NULL);
  CHECK(size == SD_TEST_SUPERFX_RAM_SIZE);
  CHECK(ram != NULL && ram[0] == 0x33); /* S-CPU $70:0000 */
  CHECK(ram != NULL && ram[1] == 0xCC); /* S-CPU $00:6001 window */
  CHECK(ram != NULL && ram[2] == 0x99); /* S-CPU $71:0002, mirrored */
  size_t sram_size = 0;
  CHECK(sd_sram(&sram_size) == ram);
  CHECK(sram_size == SD_TEST_SUPERFX_RAM_SIZE);

  size = 1;
  CHECK(sd_mem(SD_MEM_SA1_IRAM, &size) == NULL);
  CHECK(size == 0);

  CHECK(sd_core_sram_changed()); /* change detection covers GSU RAM */
  CHECK(sd_core_sram_flush());
  CHECK(!sd_core_sram_changed());
  CHECK(file_size(gsu_srm_path) == SD_TEST_SUPERFX_RAM_SIZE);
  CHECK(first_byte(gsu_srm_path) == 0x33);

  sd_core_unload();
  CHECK(first_byte(gsu_srm_path) == 0x33);
}

/* Chip detection follows the loaded cartridge, not the previous one. */
static void test_plain_cart_after_sa1(void) {
  CHECK(sd_core_load(sa1_rom_path, save_dir));
  CHECK(sd_core_load(rom_path, save_dir));
  size_t size = 1;
  CHECK(sd_mem(SD_MEM_SA1_IRAM, &size) == NULL);
  CHECK(size == 0);
  CHECK(sd_mem(SD_MEM_CART_RAM, &size) != NULL);
  CHECK(size == 2048);
  sd_core_unload();
}

/* Program::load() changes some hacks for specific titles and never restores them; each load
 * must start from bsnes's defaults again. */
static void test_load_resets_title_hacks(void) {
  char value[64];
  sd_bsnes_test_configure("Hacks/Entropy", "High");
  sd_bsnes_test_configure("Hacks/PPU/Fast", "false");
  CHECK(sd_core_load(rom_path, save_dir));
  CHECK(sd_bsnes_test_configuration("Hacks/Entropy", value, sizeof value));
  CHECK(strcmp(value, "Low") == 0);
  CHECK(sd_bsnes_test_configuration("Hacks/PPU/Fast", value, sizeof value));
  CHECK(strcmp(value, "true") == 0);
  /* Strict save-state serialization (see sd_bsnes_before_load). */
  CHECK(sd_bsnes_test_configuration("System/Serialization/Method", value, sizeof value));
  CHECK(strcmp(value, "Strict") == 0);
  sd_core_unload();
}

/* Reset restarts the program (which writes 0x42 to SRAM once, at start) and keeps battery RAM,
 * the cartridge, the measured state size and the title's hack settings (reset is not a reload). */
static void test_reset_restarts_the_program(void) {
  sd_core_reset(); /* nothing loaded: a no-op */
  CHECK(sd_core_load(rom_path, save_dir));
  sd_core_run_frame(0);
  size_t size = 0;
  uint8_t *sram = sd_sram(&size);
  CHECK(sram != NULL);
  if (!sram) {
    sd_core_unload();
    return;
  }
  CHECK(sram[0] == 0x42);
  sram[0] = 0x00;
  sd_core_run_frame(0);
  CHECK(sram[0] == 0x00); /* the program doesn't write it again by itself */

  char value[64];
  sd_bsnes_test_configure("Hacks/Entropy", "High"); /* as Program::load() does for some titles */
  size_t state_size = sd_core_state_size();
  size_t bsnes_state_size = retro_serialize_size();
  sd_core_reset();
  sd_core_run_frame(0);
  CHECK(sram[0] == 0x42);
  CHECK(sd_sram(&size) == sram); /* same cartridge, same RAM */
  CHECK(sd_core_loaded());
  CHECK(sd_core_state_size() == state_size);
  CHECK(retro_serialize_size() == bsnes_state_size);
  CHECK(sd_bsnes_test_configuration("Hacks/Entropy", value, sizeof value));
  CHECK(strcmp(value, "High") == 0);

  /* States still round-trip after a reset. */
  uint8_t *state = malloc(state_size);
  CHECK(state != NULL);
  if (state) {
    CHECK(sd_core_state_save(state, state_size));
    CHECK(sd_core_state_load(state, state_size));
    free(state);
  }
  sd_core_unload();
  sd_bsnes_test_configure("Hacks/Entropy", "Low");
}

/* bsnes's libretro target treats .gb/.gbc paths as Super Game Boy loads and looks for the SGB
 * BIOS via GET_SYSTEM_DIRECTORY, which the host does not answer: refuse them up front. */
static void test_game_boy_paths_are_rejected(void) {
  char gb_path[1100];
  snprintf(gb_path, sizeof gb_path, "%s.gb", rom_path); /* a real file, just misnamed */
  CHECK(sd_build_test_rom(gb_path, false));
  CHECK(!sd_core_load(gb_path, save_dir));
  CHECK(!sd_core_loaded());
  snprintf(gb_path, sizeof gb_path, "%s.gbc", rom_path);
  CHECK(sd_build_test_rom(gb_path, false));
  CHECK(!sd_core_load(gb_path, save_dir));
  CHECK(!sd_core_loaded());
}

static void test_save_dir_too_long_is_rejected(void) {
  char long_dir[2048];
  memset(long_dir, 'a', sizeof long_dir - 1);
  long_dir[0] = '/';
  long_dir[sizeof long_dir - 1] = '\0';
  CHECK(!sd_core_load(rom_path, long_dir));
  CHECK(!sd_core_loaded());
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
  snprintf(pending_dir, sizeof pending_dir, "%s/.pending", save_dir);
  snprintf(pal_rom_path, sizeof pal_rom_path, "%s/pal.sfc", argv[1]);
  snprintf(pal_save_dir, sizeof pal_save_dir, "%s/saves-pal", argv[1]);
  snprintf(sa1_rom_path, sizeof sa1_rom_path, "%s/sa1.sfc", argv[1]);
  snprintf(sa1_srm_path, sizeof sa1_srm_path, "%s/sa1.srm", save_dir);
  snprintf(gsu_rom_path, sizeof gsu_rom_path, "%s/gsu.sfc", argv[1]);
  snprintf(gsu_srm_path, sizeof gsu_srm_path, "%s/gsu.srm", save_dir);
  snprintf(nosave_rom_path, sizeof nosave_rom_path, "%s/nosave.sfc", argv[1]);
  snprintf(nosave_dir, sizeof nosave_dir, "%s/saves-nosave", argv[1]);
  mkdir(save_dir, 0755);
  remove(srm_path);
  remove(sa1_srm_path);
  remove(gsu_srm_path);
  remove(pending_dir); /* a file left by an interrupted run */
  rmdir(pending_dir);
  char pal_srm[1100];
  snprintf(pal_srm, sizeof pal_srm, "%s/pal.srm", pal_save_dir);
  remove(pal_srm);
  rmdir(pal_save_dir);
  if (!sd_build_test_rom(rom_path, false) || !sd_build_test_rom(pal_rom_path, true) ||
      !sd_build_test_sa1_rom(sa1_rom_path) || !sd_build_test_superfx_rom(gsu_rom_path) ||
      !write_no_battery_rom(nosave_rom_path)) {
    fprintf(stderr, "could not write test ROMs in %s\n", argv[1]);
    return 1;
  }

  test_missing_rom_fails();
  test_load_and_run_produces_video();
  test_audio_is_produced();
  test_sram_and_wram_bridge();
  test_sram_flush_is_atomic_and_tracks_changes();
  test_flush_ignores_stale_pending_files();
  test_failed_flush_keeps_previous_save();
  test_state_round_trip_is_deterministic();
  test_input_reaches_the_game();
  test_unload_writes_srm();
  test_reload_matches_disk();
  test_unload_without_pending_keeps_previous_save();
  test_no_battery_cart();
  test_save_dir_too_long_is_rejected();
  test_game_boy_paths_are_rejected();
  test_pal_then_ntsc();
  test_output_rate_survives_reload();
  test_sa1_cart_ram_and_iram();
  test_superfx_cart_ram();
  test_plain_cart_after_sa1();
  test_load_resets_title_hacks();
  test_reset_restarts_the_program();
  TEST_EXIT("host");
}
