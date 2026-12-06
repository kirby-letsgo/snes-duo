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

/* Writes a 32 KiB NTSC SA-1 cartridge (map mode $23, type $35: SA-1 + RAM + battery) with
 * 8 KiB BW-RAM to `path`. bsnes boots it with the SA-1 CPU held in reset; the S-CPU runs:
 *   SEI; LDA #$FF; STA $2229     -> SIWP: allow S-CPU writes to all of I-RAM
 *   LDA #$80; STA $2226          -> SBWE: allow S-CPU writes to BW-RAM
 *   LDA #$5A; STA $3000          -> I-RAM[0] = 0x5A
 *   LDA #$A5; STA $6000          -> BW-RAM[0] = 0xA5 (via the $6000 window, block 0)
 *   LDA #$C3; STA $400001        -> BW-RAM[1] = 0xC3 (linear bank $40)
 *   loop: INC $10; BRA loop      -> WRAM $7E0010 counts forever */
#define SD_TEST_SA1_BWRAM_SIZE (8 * 1024)
bool sd_build_test_sa1_rom(const char *path);

/* Writes a 32 KiB NTSC Super FX cartridge (map mode $20, type $15: GSU + RAM + battery) with
 * 64 KiB GSU RAM, sized by the extended header's expansion RAM byte ($7FBD), to `path`. The
 * GSU never starts; the S-CPU runs:
 *   SEI; LDA #$33; STA $700000   -> RAM[0] = 0x33 (linear bank $70)
 *   LDA #$CC; STA $6001          -> RAM[1] = 0xCC (via the $6000 window)
 *   LDA #$99; STA $710002        -> RAM[0x10002 mod 64 KiB] = RAM[2] = 0x99
 *   loop: INC $10; BRA loop      -> WRAM $7E0010 counts forever */
#define SD_TEST_SUPERFX_RAM_SIZE (64 * 1024)
bool sd_build_test_superfx_rom(const char *path);
