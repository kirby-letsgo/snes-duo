// Compiles bsnes's libretro target in this translation unit so the helpers below can reach its
// file-static state without patching the engine/bsnes submodule. bsnes.cmake builds this file
// in place of target-libretro/libretro.cpp.
#include "libretro.cpp"

#include "bsnes_libretro.h"

#include <cstring>

namespace {
// WRAM/VRAM power-on fill ("Hacks/Entropy"). Always "Low" in the app; test builds may pin it.
const char *entropy_level = "Low";
}  // namespace

extern "C" void sd_bsnes_before_load(void) {
  // Program::load() (target-libretro/program.cpp) changes these for specific titles and never
  // restores them. Defaults are from sfc/interface/configuration.hpp. flush_variables() runs
  // after this inside retro_load_game and re-applies any core options on top.
  emulator->configure("Hacks/PPU/Fast", true);
  emulator->configure("Hacks/DSP/Fast", true);
  emulator->configure("Hacks/PPU/RenderCycle", 512);
  emulator->configure("Hacks/Entropy", entropy_level);

  // retro_serialize makes "synchronized" states: no coroutine stacks are saved, and loading one
  // restarts every thread at the top of its Enter() loop, so System::runToSave must first park
  // every thread at an instruction boundary. The default "Fast" method (runToSaveFast in
  // sfc/system/system.cpp) stops waiting on a thread as soon as *any* thread reports
  // Synchronized. When the SMP touches $F4-$F7 it first switches to the CPU (sfc/smp/io.cpp),
  // the CPU then reports Synchronized, and the SMP is saved mid-instruction: PC already past
  // the opcode, port write not yet done. On load that write is lost; in a CPU<->SMP upload
  // handshake (Chrono Trigger's battle transition) the ack never arrives and the game hangs.
  // "Strict" restarts until every thread reached its boundary with no switch in between. The
  // state format is unchanged. Upstream bsnes (as of 4412031b8) still defaults to Fast and only
  // forces Strict for Star Ocean, Tales of Phantasia (v111.6) and the Super Game Boy (b8dcfcd).
  if (!emulator->configure("System/Serialization/Method", "Strict") && libretro_print) {
    libretro_print(RETRO_LOG_ERROR, "could not select Strict save-state serialization\n");
  }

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

// serialize(false) (sfc/system/serialization.cpp) appends cpu/smp/ppu/coprocessor stacks
// (Thread::serializeStack) and never calls runToSave, so the Strict setting above does not apply
// to it. On a libco backend that can't serialize stacks (co_serializable() == 0; aarch64 and
// amd64 can) bsnes silently makes a synchronized state instead: still correct, just a slower load.
extern "C" size_t sd_bsnes_fast_state_size(void) { return emulator->serialize(false).size(); }

// System::serialize always builds its own serializer (the one allocation nall gives us no way to
// avoid), so hand that buffer to the caller instead of copying it out.
extern "C" bool sd_bsnes_fast_state_visit(size_t size, void (*fn)(const void *state, void *ctx),
                                          void *ctx) {
  serializer s = emulator->serialize(false);
  if (s.size() != size) return false;
  fn(s.data(), ctx);
  return true;
}

extern "C" bool sd_bsnes_fast_state_load(const void *buf, size_t size) {
  serializer s(static_cast<const uint8_t *>(buf), (uint)size);
  return emulator->unserialize(s);
}

#ifdef SD_TEST_HOOKS
extern "C" void sd_bsnes_audio_batch(unsigned *index, unsigned *max) {
  *index = audio_buffer_index;
  *max = audio_buffer_max;
}

extern "C" void sd_bsnes_test_entropy(const char *level) {
  entropy_level = level ? level : "Low";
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
