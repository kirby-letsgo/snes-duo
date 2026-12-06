// Compiles bsnes's libretro target in this translation unit so the helpers below can reach its
// file-static state without patching the engine/bsnes submodule. bsnes.cmake builds this file
// in place of target-libretro/libretro.cpp.
#include "libretro.cpp"

#include "bsnes_libretro.h"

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

extern "C" void sd_bsnes_audio_batch(unsigned *index, unsigned *max) {
  *index = audio_buffer_index;
  *max = audio_buffer_max;
}
