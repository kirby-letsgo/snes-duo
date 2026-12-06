// Compiles bsnes's libretro target in this translation unit so the helpers below can reach its
// file-static state without patching the engine/bsnes submodule. bsnes.cmake builds this file
// in place of target-libretro/libretro.cpp.
#include "libretro.cpp"

#include "bsnes_libretro.h"

#include <cstring>

extern "C" void sd_bsnes_before_load(void) {
  // Program::load() (target-libretro/program.cpp) changes these for specific titles and never
  // restores them. Defaults are from sfc/interface/configuration.hpp. flush_variables() runs
  // after this inside retro_load_game and re-applies any core options on top.
  emulator->configure("Hacks/PPU/Fast", true);
  emulator->configure("Hacks/DSP/Fast", true);
  emulator->configure("Hacks/PPU/RenderCycle", 512);
  emulator->configure("Hacks/Entropy", "Low");

  // loadSuperFamicom() only assigns the ROM sections the new game has, so a previous game's
  // data/expansion/firmware ROMs (and a stale Game Boy / BS Memory location) would linger.
  program->superFamicom = {};
  program->gameBoy = {};
  program->bsMemory = {};
}

extern "C" void sd_bsnes_after_load(void) {
  audio_buffer_index = 0;
  audio_buffer_max = retro_get_region() == RETRO_REGION_NTSC ? (SAMPLERATE / 60) * 2 : AUDIOBUFSIZE;
}

extern "C" void sd_bsnes_save_ram(void) { program->save(); }

#ifdef SD_TEST_HOOKS
extern "C" void sd_bsnes_audio_batch(unsigned *index, unsigned *max) {
  *index = audio_buffer_index;
  *max = audio_buffer_max;
}

extern "C" void sd_bsnes_test_configure(const char *name, const char *value) {
  emulator->configure(name, value);
}

extern "C" bool sd_bsnes_test_configuration(const char *name, char *out, size_t cap) {
  string value = emulator->configuration(name);
  size_t length = (size_t)value.size();
  if (length + 1 > cap) return false;
  memcpy(out, value.data(), length + 1);
  return true;
}
#endif
