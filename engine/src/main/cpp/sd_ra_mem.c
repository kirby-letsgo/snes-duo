#include "sd_ra_mem.h"

#include <stdbool.h>

#include "snes_bridge.h"

/* The byte behind RA [address], or NULL when nothing is there. */
static const uint8_t *locate(uint32_t address, sd_mem_fn mem) {
  int region;
  uint32_t start;
  if (address < SD_RA_CART_RAM_BASE) {
    region = SD_MEM_WRAM;
    start = 0;
  } else if (address < SD_RA_IRAM_BASE) {
    region = SD_MEM_CART_RAM;
    start = SD_RA_CART_RAM_BASE;
  } else if (address < SD_RA_IRAM_END) {
    region = SD_MEM_SA1_IRAM;
    start = SD_RA_IRAM_BASE;
  } else {
    return NULL;
  }
  size_t size = 0;
  const uint8_t *base = mem(region, &size);
  size_t offset = address - start;
  return base && offset < size ? base + offset : NULL;
}

uint32_t sd_ra_mem_read(uint32_t address, uint8_t *out, uint32_t n, sd_mem_fn mem) {
  uint32_t done = 0;
  while (done < n) {
    uint32_t at = address + done;
    if (at < address) break; /* wrapped past $FFFFFFFF */
    const uint8_t *byte = locate(at, mem);
    if (!byte) break;
    out[done++] = *byte;
  }
  return done;
}
