#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* How the cartridge's RAM appears on the S-CPU bus; the app picks it from the ROM header. The
 * values are shared with Kotlin (NativeScript.CART_*). */
enum sd_cart_map {
  SD_CART_NONE = 0,  /* no cart RAM on the bus (mem.sram still reads it by offset) */
  SD_CART_LOROM = 1, /* $70-$7D,$F0-$FF:0000-7FFF */
  SD_CART_HIROM = 2, /* $20-$3F,$A0-$BF:6000-7FFF */
  SD_CART_SA1 = 3,   /* I-RAM $00-$3F/$80-$BF:3000-37FF; BW-RAM $40-$4F:0000-FFFF */
  SD_CART_SUPERFX =
      4, /* GSU RAM $70-$71,$F0-$F1:0000-FFFF; first 8 KiB at $00-$3F/$80-$BF:6000-7FFF */
};

/* A memory region's buffer and size: sd_mem() from snes_bridge.h, or a fake in tests. */
typedef uint8_t *(*sd_mem_fn)(int region, size_t *size);

/* Where a bus address lands: an SD_MEM_* region and an offset into its buffer. */
struct sd_bus_ref {
  int region;
  size_t offset;
};

/* Maps the 24-bit bus address [addr] for a cartridge mapped as [cart_map]. False when nothing
 * readable is there: I/O, ROM, open bus, or a region the loaded cartridge lacks. */
bool sd_bus_map(uint32_t addr, int cart_map, sd_mem_fn mem, struct sd_bus_ref *out);

/* Reads one byte at a bus address; false when unmapped. */
bool sd_bus_read8(uint32_t addr, int cart_map, sd_mem_fn mem, uint8_t *out);

/* Writes one byte at a bus address that maps to WRAM ($7E/$7F or the low mirror); false for
 * anything else. */
bool sd_bus_write_wram8(uint32_t addr, sd_mem_fn mem, uint8_t value);

#ifdef __cplusplus
}
#endif
