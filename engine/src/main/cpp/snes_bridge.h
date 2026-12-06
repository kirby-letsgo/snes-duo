#pragma once
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Direct pointers into bsnes's memory. Valid while a game is loaded; read/write only on the
 * emulation thread between frames. bsnes's own retro_get_memory_data returns NULL, so these
 * replace it. */

/* Work RAM, 128 KiB: SNES bus $7E0000-$7FFFFF maps to offsets 0x00000-0x1FFFF. */
uint8_t *sd_wram(size_t *size);

/* Cartridge save RAM; NULL with *size == 0 when the cartridge has none. */
uint8_t *sd_sram(size_t *size);

#ifdef __cplusplus
}
#endif
