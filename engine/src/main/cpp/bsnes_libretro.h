#pragma once
#include <stdbool.h>
#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Hooks into bsnes's libretro target (compiled via bsnes_libretro.cpp) that reach its
 * file-static state. Call on the emulation thread around retro_load_game. */

/* Resets per-game state a previous title may have left behind: the hack settings that
 * Program::load() overrides per title, and the previous game's cartridge descriptors. */
void sd_bsnes_before_load(void);

/* Resets libretro.cpp's audio batch buffer for the loaded game's region. Upstream never resets
 * audio_buffer_index and only sets audio_buffer_max for NTSC, so a PAL game followed by an
 * NTSC game could write past audio_buffer. */
void sd_bsnes_after_load(void);

/* Asks bsnes to write its battery save files now (Program::save), to the directory the host
 * returns for RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY. No-op when nothing is loaded. */
void sd_bsnes_save_ram(void);

/* In-process ("unsynchronized") states, for the rewind ring only. bsnes's serialize(false) skips
 * runToSave and saves each emulated thread's libco stack instead; loading one skips
 * System::power(), so it costs ~0.025 ms instead of ~7 ms for a retro_unserialize. The saved
 * stacks hold raw return addresses and pointers into this process's cothreads, so such a state is
 * valid only in this process, for the game loaded now, until the next load, reset or synchronized
 * state load: never write one to disk. The gamepad trailer is not included (see sd_pad_state_*).
 * size: exactly sd_bsnes_fast_state_size(). */
size_t sd_bsnes_fast_state_size(void);
bool sd_bsnes_fast_state_load(const void *buf, size_t size);

/* Saves a state and passes it to fn in bsnes's own buffer (`size` bytes, valid only during the
 * call) rather than copying it out. False, without calling fn, on a size mismatch. */
bool sd_bsnes_fast_state_visit(size_t size, void (*fn)(const void *state, void *ctx), void *ctx);

#ifdef SD_TEST_HOOKS
/* Test builds only. libretro.cpp's audio batch fill level and flush point, in int16 samples. */
void sd_bsnes_audio_batch(unsigned *index, unsigned *max);

/* Test builds only. The power-on memory fill every later load uses: "None" (zeros, so boots
 * are deterministic), "Low" (the app's setting: a seeded pattern) or "High" (random bytes).
 * NULL restores "Low". The string must outlive the loads. */
void sd_bsnes_test_entropy(const char *level);

/* Test builds only. Sets / reads one bsnes configuration value, e.g. "Hacks/Entropy".
 * Reading copies the value with its terminator into out; false if it doesn't fit. */
void sd_bsnes_test_configure(const char *name, const char *value);
bool sd_bsnes_test_configuration(const char *name, char *out, size_t cap);
#endif

#ifdef __cplusplus
}
#endif
