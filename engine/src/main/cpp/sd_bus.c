#include "sd_bus.h"

#include "snes_bridge.h"

static bool system_bank(uint32_t bank) { return bank <= 0x3Fu || (bank >= 0x80u && bank <= 0xBFu); }

static bool exact(int region, size_t offset, sd_mem_fn mem, struct sd_bus_ref *out) {
  size_t size = 0;
  if (!mem(region, &size) || offset >= size) return false;
  out->region = region;
  out->offset = offset;
  return true;
}

/* A region the bus repeats every `size` bytes. */
static bool mirrored(int region, size_t offset, sd_mem_fn mem, struct sd_bus_ref *out) {
  size_t size = 0;
  if (!mem(region, &size) || size == 0) return false;
  out->region = region;
  out->offset = offset % size;
  return true;
}

static bool cart_lorom(uint32_t bank, uint32_t lo, sd_mem_fn mem, struct sd_bus_ref *out) {
  uint32_t b = bank & 0x7Fu;
  if (b < 0x70u || lo >= 0x8000u) return false;
  return mirrored(SD_MEM_CART_RAM, (size_t)(b - 0x70u) * 0x8000u + lo, mem, out);
}

static bool cart_hirom(uint32_t bank, uint32_t lo, sd_mem_fn mem, struct sd_bus_ref *out) {
  uint32_t b = bank & 0x7Fu;
  if (b < 0x20u || b > 0x3Fu || lo < 0x6000u || lo >= 0x8000u) return false;
  return mirrored(SD_MEM_CART_RAM, (size_t)(b - 0x20u) * 0x2000u + (lo - 0x6000u), mem, out);
}

static bool cart_sa1(uint32_t bank, uint32_t lo, sd_mem_fn mem, struct sd_bus_ref *out) {
  if (system_bank(bank) && lo >= 0x3000u && lo < 0x3800u)
    return exact(SD_MEM_SA1_IRAM, lo - 0x3000u, mem, out);
  if (bank >= 0x40u && bank <= 0x4Fu)
    return mirrored(SD_MEM_CART_RAM, ((size_t)(bank - 0x40u) << 16) | lo, mem, out);
  return false;
}

static bool cart_superfx(uint32_t bank, uint32_t lo, sd_mem_fn mem, struct sd_bus_ref *out) {
  if (bank == 0x70u || bank == 0x71u || bank == 0xF0u || bank == 0xF1u)
    return mirrored(SD_MEM_CART_RAM, ((size_t)(bank & 1u) << 16) | lo, mem, out);
  if (system_bank(bank) && lo >= 0x6000u && lo < 0x8000u)
    return mirrored(SD_MEM_CART_RAM, lo - 0x6000u, mem, out);
  return false;
}

bool sd_bus_map(uint32_t addr, int cart_map, sd_mem_fn mem, struct sd_bus_ref *out) {
  if (!mem || !out || addr > 0xFFFFFFu) return false;
  uint32_t bank = addr >> 16;
  uint32_t lo = addr & 0xFFFFu;
  if (bank == 0x7Eu || bank == 0x7Fu) return exact(SD_MEM_WRAM, addr - 0x7E0000u, mem, out);
  if (system_bank(bank) && lo < 0x2000u) return exact(SD_MEM_WRAM, lo, mem, out);
  switch (cart_map) {
  case SD_CART_LOROM:
    return cart_lorom(bank, lo, mem, out);
  case SD_CART_HIROM:
    return cart_hirom(bank, lo, mem, out);
  case SD_CART_SA1:
    return cart_sa1(bank, lo, mem, out);
  case SD_CART_SUPERFX:
    return cart_superfx(bank, lo, mem, out);
  default:
    return false;
  }
}

bool sd_bus_read8(uint32_t addr, int cart_map, sd_mem_fn mem, uint8_t *out) {
  struct sd_bus_ref ref;
  if (!sd_bus_map(addr, cart_map, mem, &ref)) return false;
  size_t size = 0;
  uint8_t *buf = mem(ref.region, &size);
  if (!buf || ref.offset >= size) return false;
  *out = buf[ref.offset];
  return true;
}

bool sd_bus_write_wram8(uint32_t addr, sd_mem_fn mem, uint8_t value) {
  struct sd_bus_ref ref;
  if (!sd_bus_map(addr, SD_CART_NONE, mem, &ref) || ref.region != SD_MEM_WRAM) return false;
  size_t size = 0;
  uint8_t *buf = mem(SD_MEM_WRAM, &size);
  if (!buf || ref.offset >= size) return false;
  buf[ref.offset] = value;
  return true;
}
