#include "sd_bus.h"
#include "snes_bridge.h"
#include "test.h"

int sd_test_failures = 0;

static uint8_t wram[0x20000];
static uint8_t cart[0x2000];
static uint8_t iram[0x800];
static size_t cart_size;
static size_t iram_size;

static uint8_t *mem(int region, size_t *size) {
  switch (region) {
  case SD_MEM_WRAM:
    *size = sizeof(wram);
    return wram;
  case SD_MEM_CART_RAM:
    *size = cart_size;
    return cart_size ? cart : NULL;
  case SD_MEM_SA1_IRAM:
    *size = iram_size;
    return iram_size ? iram : NULL;
  default:
    *size = 0;
    return NULL;
  }
}

static bool at(uint32_t addr, int cart_map, int region, size_t offset) {
  struct sd_bus_ref ref;
  return sd_bus_map(addr, cart_map, mem, &ref) && ref.region == region && ref.offset == offset;
}

static bool none(uint32_t addr, int cart_map) {
  struct sd_bus_ref ref;
  return !sd_bus_map(addr, cart_map, mem, &ref);
}

int main(void) {
  cart_size = sizeof(cart);
  iram_size = sizeof(iram);

  /* WRAM and its low mirror in the system banks. */
  CHECK(at(0x7E0000, SD_CART_NONE, SD_MEM_WRAM, 0));
  CHECK(at(0x7FFFFF, SD_CART_NONE, SD_MEM_WRAM, 0x1FFFF));
  CHECK(at(0x001234, SD_CART_NONE, SD_MEM_WRAM, 0x1234));
  CHECK(at(0x3F1FFF, SD_CART_NONE, SD_MEM_WRAM, 0x1FFF));
  CHECK(at(0x801000, SD_CART_NONE, SD_MEM_WRAM, 0x1000));
  CHECK(at(0xBF0000, SD_CART_NONE, SD_MEM_WRAM, 0));
  CHECK(none(0x002000, SD_CART_NONE)); /* I/O */
  CHECK(none(0x002100, SD_CART_NONE));
  CHECK(none(0x401000, SD_CART_NONE)); /* not a system bank */
  CHECK(none(0xC01000, SD_CART_NONE));
  CHECK(none(0x808000, SD_CART_NONE)); /* ROM */
  CHECK(none(0x1000000, SD_CART_NONE));
  CHECK(none(0x700000, SD_CART_NONE)); /* cart RAM needs a map kind */

  /* LoROM cart RAM, mirrored to its size. */
  CHECK(at(0x700000, SD_CART_LOROM, SD_MEM_CART_RAM, 0));
  CHECK(at(0x700123, SD_CART_LOROM, SD_MEM_CART_RAM, 0x123));
  CHECK(at(0x710000, SD_CART_LOROM, SD_MEM_CART_RAM, 0)); /* 0x8000 mod 0x2000 */
  CHECK(at(0xF00456, SD_CART_LOROM, SD_MEM_CART_RAM, 0x456));
  CHECK(none(0x708000, SD_CART_LOROM));
  CHECK(none(0x306000, SD_CART_LOROM));
  CHECK(at(0x7E0000, SD_CART_LOROM, SD_MEM_WRAM, 0)); /* WRAM wins */

  /* HiROM cart RAM. */
  CHECK(at(0x206000, SD_CART_HIROM, SD_MEM_CART_RAM, 0));
  CHECK(at(0x207FFF, SD_CART_HIROM, SD_MEM_CART_RAM, 0x1FFF));
  CHECK(at(0x216000, SD_CART_HIROM, SD_MEM_CART_RAM, 0)); /* 0x2000 mod 0x2000 */
  CHECK(at(0xA06001, SD_CART_HIROM, SD_MEM_CART_RAM, 1));
  CHECK(none(0x205FFF, SD_CART_HIROM));
  CHECK(none(0x106000, SD_CART_HIROM));

  /* SA-1: I-RAM and linear BW-RAM; the $6000 window depends on a register, so it is unmapped. */
  CHECK(at(0x003000, SD_CART_SA1, SD_MEM_SA1_IRAM, 0));
  CHECK(at(0x8037FF, SD_CART_SA1, SD_MEM_SA1_IRAM, 0x7FF));
  CHECK(none(0x003800, SD_CART_SA1));
  CHECK(none(0x003000, SD_CART_NONE));
  CHECK(at(0x400000, SD_CART_SA1, SD_MEM_CART_RAM, 0));
  CHECK(at(0x401FFF, SD_CART_SA1, SD_MEM_CART_RAM, 0x1FFF));
  CHECK(at(0x410000, SD_CART_SA1, SD_MEM_CART_RAM, 0));
  CHECK(none(0x006000, SD_CART_SA1));

  /* Super FX: banks $70/$71 (+$F0/$F1) and the first 8 KiB at $6000. */
  CHECK(at(0x700010, SD_CART_SUPERFX, SD_MEM_CART_RAM, 0x10));
  CHECK(at(0xF00001, SD_CART_SUPERFX, SD_MEM_CART_RAM, 1));
  CHECK(at(0x710000, SD_CART_SUPERFX, SD_MEM_CART_RAM, 0)); /* 0x10000 mod 0x2000 */
  CHECK(at(0x006010, SD_CART_SUPERFX, SD_MEM_CART_RAM, 0x10));
  CHECK(none(0x720000, SD_CART_SUPERFX));

  /* Regions the cartridge lacks. */
  iram_size = 0;
  CHECK(none(0x003000, SD_CART_SA1));
  cart_size = 0;
  CHECK(none(0x700000, SD_CART_LOROM));
  CHECK(none(0x400000, SD_CART_SA1));
  cart_size = sizeof(cart);
  iram_size = sizeof(iram);

  /* Reading and WRAM-only writing. */
  wram[5] = 0xAA;
  cart[0] = 0x11;
  uint8_t v = 0;
  CHECK(sd_bus_read8(0x7E0005, SD_CART_NONE, mem, &v) && v == 0xAA);
  CHECK(sd_bus_read8(0x700000, SD_CART_LOROM, mem, &v) && v == 0x11);
  CHECK(!sd_bus_read8(0x002100, SD_CART_LOROM, mem, &v));
  CHECK(sd_bus_write_wram8(0x7E0006, mem, 9) && wram[6] == 9);
  CHECK(sd_bus_write_wram8(0x000007, mem, 8) && wram[7] == 8);
  CHECK(!sd_bus_write_wram8(0x700000, mem, 1) && cart[0] == 0x11);
  CHECK(!sd_bus_map(0x7E0000, SD_CART_NONE, NULL, &(struct sd_bus_ref){0}));
  TEST_EXIT("bus");
}
