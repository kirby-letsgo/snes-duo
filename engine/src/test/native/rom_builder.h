#pragma once
#include <stdbool.h>

/* Writes a 32 KiB LoROM cartridge (2 KiB battery SRAM; NTSC, or PAL when `pal`) to `path`.
 * Its program:
 *   SEI; LDA #$42; STA $700000   -> first SRAM byte becomes 0x42
 *   LDA #$01; STA $4200          -> enable auto-joypad read
 *   loop: LDA $4218; STA $12     -> WRAM $7E0012 = JOY1L (A X L R ....)
 *         LDA $4219; STA $13     -> WRAM $7E0013 = JOY1H (B Y Sel Start Up Down Left Right)
 *         INC $10; BRA loop      -> WRAM $7E0010 counts forever */
bool sd_build_test_rom(const char *path, bool pal);
