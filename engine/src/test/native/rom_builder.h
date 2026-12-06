#pragma once
#include <stdbool.h>

/* Writes a 32 KiB LoROM cartridge (2 KiB battery SRAM, NTSC) to `path`. Its program:
 *   SEI; LDA #$42; STA $700000   -> first SRAM byte becomes 0x42
 *   loop: INC $10; BRA loop      -> WRAM $7E0010 counts forever */
bool sd_build_test_rom(const char *path);
