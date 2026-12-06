#include "snes_bridge.h"

#include <sfc/sfc.hpp>

#include <cstring>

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

// --- Controller state that bsnes's synchronized save states drop -----------------------------
// ControllerPort::serialize (sfc/controller/controller.cpp) is empty, and System::power(), which
// System::unserialize calls, reconnects each port with a fresh Gamepad (latched = 0, counter = 0,
// no buttons). A state saved while the auto-joypad read is in progress (scanline vdisp, about
// 130 clocks after the frame event where retro_run returns, so runToSave lands there
// regularly), or between a game's manual $4016 strobe and its reads, therefore loses the pad's
// latch, shift position and latched buttons, and the next read returns the wrong input.
//
// Gamepad keeps these fields private. Grant<> below is the explicit-instantiation access idiom:
// [temp.explicit] lets an explicit instantiation name a private member, so instantiating
// Grant<Tag, &Gamepad::field> defines a friend get(Tag) that returns the member pointer. It is
// standard C++ and needs no change to the engine/bsnes submodule; if bsnes renames a field this
// fails to compile rather than misbehaving.
namespace {
namespace sd_pad_access {
template <typename Tag, typename Tag::type Member> struct Grant {
  friend typename Tag::type get(Tag) { return Member; }
};
#define SD_PAD_FIELD(name, T)                                                                      \
  struct name##_t {                                                                                \
    using type = T SuperFamicom::Gamepad::*;                                                       \
    friend type get(name##_t);                                                                     \
  };                                                                                               \
  template struct Grant<name##_t, &SuperFamicom::Gamepad::name>;
SD_PAD_FIELD(latched, bool)
SD_PAD_FIELD(counter, uint)
SD_PAD_FIELD(b, boolean)
SD_PAD_FIELD(y, boolean)
SD_PAD_FIELD(select, boolean)
SD_PAD_FIELD(start, boolean)
SD_PAD_FIELD(up, boolean)
SD_PAD_FIELD(down, boolean)
SD_PAD_FIELD(left, boolean)
SD_PAD_FIELD(right, boolean)
SD_PAD_FIELD(a, boolean)
SD_PAD_FIELD(x, boolean)
SD_PAD_FIELD(l, boolean)
SD_PAD_FIELD(r, boolean)
#undef SD_PAD_FIELD
} // namespace sd_pad_access

// Per port: [0] 1 = gamepad present, [1] latched, [2..3] counter (LE, 0..16), [4..5] buttons
// bitmask, bit i = each_button() field i (b,y,select,start,up,down,left,right,a,x,l,r).
constexpr size_t kPadBytes = 6;

SuperFamicom::Gamepad *pad(unsigned port) {
  auto &cp = port == 0 ? SuperFamicom::controllerPort1 : SuperFamicom::controllerPort2;
  return dynamic_cast<SuperFamicom::Gamepad *>(cp.device);
}

template <typename F> void each_button(SuperFamicom::Gamepad *g, F f) {
  using namespace sd_pad_access;
  boolean SuperFamicom::Gamepad::*const fields[] = {
      get(b_t{}),    get(y_t{}),     get(select_t{}), get(start_t{}), get(up_t{}), get(down_t{}),
      get(left_t{}), get(right_t{}), get(a_t{}),      get(x_t{}),     get(l_t{}),  get(r_t{})};
  for (unsigned i = 0; i < 12; i++) f(i, g->*fields[i]);
}
} // namespace

extern "C" size_t sd_pad_state_size(void) { return 2 * kPadBytes; }

extern "C" void sd_pad_state_save(uint8_t *out) {
  using namespace sd_pad_access;
  for (unsigned port = 0; port < 2; port++, out += kPadBytes) {
    std::memset(out, 0, kPadBytes);
    auto *g = pad(port);
    if (!g) continue;
    unsigned counter = g->*get(counter_t{});
    unsigned buttons = 0;
    each_button(g, [&](unsigned i, boolean &v) { buttons |= (bool)v << i; });
    out[0] = 1;
    out[1] = g->*get(latched_t{});
    out[2] = counter & 0xff;
    out[3] = counter >> 8;
    out[4] = buttons & 0xff;
    out[5] = buttons >> 8;
  }
}

extern "C" void sd_pad_state_load(const uint8_t *in) {
  using namespace sd_pad_access;
  for (unsigned port = 0; port < 2; port++, in += kPadBytes) {
    auto *g = pad(port);
    if (!g || !in[0]) continue;
    unsigned counter = in[2] | in[3] << 8;
    unsigned buttons = in[4] | in[5] << 8;
    g->*get(latched_t{}) = in[1] != 0;
    g->*get(counter_t{}) = counter > 16 ? 16 : counter;
    each_button(g, [&](unsigned i, boolean &v) { v = (buttons >> i) & 1; });
  }
}
