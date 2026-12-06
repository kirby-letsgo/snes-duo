#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* SNES joypad bits; bit n == libretro RETRO_DEVICE_ID_JOYPAD id n. */
enum {
  SD_BTN_B = 1u << 0,
  SD_BTN_Y = 1u << 1,
  SD_BTN_SELECT = 1u << 2,
  SD_BTN_START = 1u << 3,
  SD_BTN_UP = 1u << 4,
  SD_BTN_DOWN = 1u << 5,
  SD_BTN_LEFT = 1u << 6,
  SD_BTN_RIGHT = 1u << 7,
  SD_BTN_A = 1u << 8,
  SD_BTN_X = 1u << 9,
  SD_BTN_L = 1u << 10,
  SD_BTN_R = 1u << 11,
};

/* All functions: call from one thread (the emulation thread). */

/* Loads the ROM file at rom_path. bsnes reads battery saves from
 * <save_dir>/<rom file name without extension>.srm and writes them on unload and on
 * sd_core_sram_flush(), always atomically (see sd_core_sram_flush). Refuses .gb/.gbc paths
 * (bsnes would treat them as Super Game Boy loads needing a BIOS from a system directory). */
bool sd_core_load(const char *rom_path, const char *save_dir);
void sd_core_unload(void);
bool sd_core_loaded(void);

/* Writes the battery save now. bsnes writes its save files into <save_dir>/.pending; the .srm is
 * checked against battery RAM (bsnes ignores I/O errors), then each file is fsynced and renamed
 * over its namesake in <save_dir>, so a crash or a failed write leaves the previous save intact.
 * Unload writes the same way; if .pending can't be used there, unload writes nothing and keeps the
 * previous save (never writes straight into <save_dir>, which could truncate it). True when the
 * save was written, or the game has no battery RAM; false when nothing is loaded or the write
 * failed (sd_core_sram_changed then stays true). */
bool sd_core_sram_flush(void);

/* True when battery save RAM (sd_mem(SD_MEM_CART_RAM)) differs from what was last loaded from or
 * written to disk; false for games without battery RAM. Compares all of it: call every few
 * frames, not every frame. */
bool sd_core_sram_changed(void);

/* Runs one frame with port-1 buttons held (SD_BTN_* bits). */
void sd_core_run_frame(uint32_t buttons);

/* Presses the console's reset button: the game restarts; battery RAM, the loaded cartridge, the
 * title's hack settings and sd_core_state_size() stay. No-op when nothing is loaded. */
void sd_core_reset(void);

/* Latest frame, XRGB8888 (bytes B,G,R,X), tightly packed. NULL before the first frame. */
const uint32_t *sd_core_video(int *width, int *height);

/* Frames per second of the loaded game (NTSC ~60.0988, PAL ~50.007). */
double sd_core_fps(void);

/* Rate (frames/s) the caller plays audio at; already includes any rate-control nudge. */
void sd_core_set_output_rate(double rate);

/* Copies up to max_frames interleaved stereo frames at the output rate. Returns frames copied. */
size_t sd_core_audio_read(int16_t *out, size_t max_frames);

/* Save states. sd_core_state_size() is the full size of a state: bsnes's blob plus a small
 * gamepad trailer that bsnes itself does not save. sd_core_state_save needs at least that many
 * bytes and writes exactly that many. sd_core_state_load takes exactly that size, or a legacy
 * state of exactly the bsnes part (saved before the trailer existed). */
size_t sd_core_state_size(void);
bool sd_core_state_save(void *buf, size_t size);
bool sd_core_state_load(const void *buf, size_t size);

/* Rewind. Snapshots are in-process bsnes states (sd_bsnes_fast_state_*) plus the gamepad
 * trailer, kept in memory only (rewind.h). The history is emptied by sd_core_load,
 * sd_core_unload, sd_core_reset and a successful sd_core_state_load: an in-process state must
 * never be restored across any of those.
 *
 * sd_core_rewind_configure: (re)creates the history for the loaded game with `budget` bytes for
 * compressed snapshots (plus about 3 uncompressed states). 0 turns rewind off and frees it. False
 * when nothing is loaded or memory is short (rewind is then off). */
bool sd_core_rewind_configure(size_t budget);

/* Records the current moment as the newest snapshot. Call between frames. False when rewind is
 * off or the state couldn't be taken. */
bool sd_core_rewind_capture(void);

/* Steps back: restores the newest snapshot and removes it, except the last one, which is restored
 * and kept (holding rewind at the oldest moment stays there). The picture updates only when the
 * next frame runs. False when rewind is off or the history is empty. */
bool sd_core_rewind_step(void);

/* Snapshots held (0 when rewind is off). */
size_t sd_core_rewind_count(void);

#ifdef __cplusplus
}
#endif
