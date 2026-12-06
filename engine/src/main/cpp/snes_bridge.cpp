#include "snes_bridge.h"

#include <sfc/sfc.hpp>

extern "C" uint8_t *sd_wram(size_t *size) {
  *size = sizeof(SuperFamicom::cpu.wram);
  return SuperFamicom::cpu.wram;
}

extern "C" uint8_t *sd_sram(size_t *size) {
  auto &ram = SuperFamicom::cartridge.ram;
  *size = ram.size();
  return *size ? ram.data() : nullptr;
}
