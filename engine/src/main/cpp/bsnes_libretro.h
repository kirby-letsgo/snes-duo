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

#ifdef SD_TEST_HOOKS
/* Test builds only. libretro.cpp's audio batch fill level and flush point, in int16 samples. */
void sd_bsnes_audio_batch(unsigned *index, unsigned *max);

/* Test builds only. Sets / reads one bsnes configuration value, e.g. "Hacks/Entropy".
 * Reading copies the value with its terminator into out; false if it doesn't fit. */
void sd_bsnes_test_configure(const char *name, const char *value);
bool sd_bsnes_test_configuration(const char *name, char *out, size_t cap);
#endif

#ifdef __cplusplus
}
#endif
