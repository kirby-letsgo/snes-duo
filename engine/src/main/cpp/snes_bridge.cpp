#include "snes_bridge.h"

#include <sfc/sfc.hpp>

namespace {

template <typename Memory> uint8_t *region(Memory &memory, size_t *size) {
  *size = memory.size();
  return *size ? memory.data() : nullptr;
}

uint8_t *none(size_t *size) {
  *size = 0;
  return nullptr;
}

} // namespace

extern "C" uint8_t *sd_mem(int which, size_t *size) {
  using namespace SuperFamicom;
  switch (which) {
  case SD_MEM_WRAM:
    *size = sizeof(cpu.wram);
    return cpu.wram;
  case SD_MEM_CART_RAM:
    // cartridge.has is reset at the start of every Cartridge::load(); the chip's memories are
    // only allocated when its board node is loaded, so size 0 still means "none".
    if (cartridge.ram.size()) return region(cartridge.ram, size);
    if (cartridge.has.SA1) return region(sa1.bwram, size);
    if (cartridge.has.SuperFX) return region(superfx.ram, size);
    return none(size);
  case SD_MEM_SA1_IRAM:
    return cartridge.has.SA1 ? region(sa1.iram, size) : none(size);
  default:
    return none(size);
  }
}

extern "C" uint8_t *sd_wram(size_t *size) { return sd_mem(SD_MEM_WRAM, size); }

extern "C" uint8_t *sd_sram(size_t *size) { return sd_mem(SD_MEM_CART_RAM, size); }
