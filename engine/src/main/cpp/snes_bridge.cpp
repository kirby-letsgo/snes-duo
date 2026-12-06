#include "snes_bridge.h"

#include <sfc/sfc.hpp>

namespace {

template <typename Memory> uint8_t *buffer(Memory &memory, size_t *size) {
  *size = memory.size();
  return *size ? memory.data() : nullptr;
}

uint8_t *none(size_t *size) {
  *size = 0;
  return nullptr;
}

} // namespace

extern "C" uint8_t *sd_mem(int region, size_t *size) {
  using namespace SuperFamicom;
  switch (region) {
  case SD_MEM_WRAM:
    *size = sizeof(cpu.wram);
    return cpu.wram;
  case SD_MEM_CART_RAM:
    // Chips that own the save RAM keep it outside cartridge.ram (sfc/cartridge/load.cpp).
    // cartridge.has is reset at the start of every Cartridge::load() but not on unload; the
    // chips' unload() resets their memories, so size 0 still means "none".
    if (cartridge.ram.size()) return buffer(cartridge.ram, size);
    if (cartridge.has.SA1) return buffer(sa1.bwram, size);
    if (cartridge.has.SuperFX) return buffer(superfx.ram, size);
    if (cartridge.has.SPC7110) return buffer(spc7110.ram, size);
    if (cartridge.has.OBC1) return buffer(obc1.ram, size);
    if (cartridge.has.HitachiDSP) return buffer(hitachidsp.ram, size);
    return none(size);
  case SD_MEM_SA1_IRAM:
    return cartridge.has.SA1 ? buffer(sa1.iram, size) : none(size);
  default:
    return none(size);
  }
}

extern "C" uint8_t *sd_wram(size_t *size) { return sd_mem(SD_MEM_WRAM, size); }

extern "C" uint8_t *sd_sram(size_t *size) { return sd_mem(SD_MEM_CART_RAM, size); }
