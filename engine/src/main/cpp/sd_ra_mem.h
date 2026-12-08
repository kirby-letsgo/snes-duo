#pragma once
#include <stdint.h>

#include "sd_bus.h"

#ifdef __cplusplus
extern "C" {
#endif

/* RetroAchievements' SNES address space (rcheevos v12.5.0 src/rcheevos/consoleinfo.c,
 * _rc_memory_regions_snes) on the host's sd_mem regions (snes_bridge.h):
 *   $000000-$01FFFF  System RAM     -> SD_MEM_WRAM, offset = address
 *   $020000-$09FFFF  Cartridge RAM  -> SD_MEM_CART_RAM, offset = address - $020000: the cart's
 *                    battery RAM, SA-1 BW-RAM or Super FX RAM, only as far as its size
 *   $0A0000-$0A07FF  SA-1 I-RAM     -> SD_MEM_SA1_IRAM, offset = address - $0A0000
 * These are RetroAchievements addresses, not SNES bus addresses (sd_bus_map doesn't apply). */
#define SD_RA_CART_RAM_BASE 0x020000u
#define SD_RA_IRAM_BASE 0x0A0000u
#define SD_RA_IRAM_END 0x0A0800u

/* Copies [n] bytes from RA [address] onward into [out]; returns how many were copied before the
 * first address with nothing behind it (0 when [address] itself is unmapped), which is what
 * rc_client's read_memory callback returns. Call only while [mem]'s buffers are valid. */
uint32_t sd_ra_mem_read(uint32_t address, uint8_t *out, uint32_t n, sd_mem_fn mem);

#ifdef __cplusplus
}
#endif
