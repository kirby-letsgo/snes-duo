#include "rom_builder.h"

#include <stdint.h>
#include <stdio.h>
#include <string.h>

#define ROM_SIZE 0x8000

bool sd_build_test_rom(const char *path, bool pal) {
  static uint8_t rom[ROM_SIZE];
  memset(rom, 0xEA, sizeof rom); /* NOP */

  static const uint8_t code[] = {
      0x78,                   /* SEI */
      0xA9, 0x42,             /* LDA #$42 */
      0x8F, 0x00, 0x00, 0x70, /* STA $700000 */
      0xA9, 0x01,             /* LDA #$01 */
      0x8D, 0x00, 0x42,       /* STA $4200: auto-joypad read on */
      0xAD, 0x18, 0x42,       /* loop ($800C): LDA $4218 */
      0x85, 0x12,             /* STA $12 */
      0xAD, 0x19, 0x42,       /* LDA $4219 */
      0x85, 0x13,             /* STA $13 */
      0xE6, 0x10,             /* INC $10 */
      0x80, 0xF2,             /* BRA loop: $800C - $801A = -14 */
  };
  memcpy(rom, code, sizeof code); /* bank $00:8000 */

  memcpy(&rom[0x7FC0], "SNESDUO TEST         ", 21); /* title, 21 bytes */
  rom[0x7FD5] = 0x20;                                /* LoROM, SlowROM */
  rom[0x7FD6] = 0x02;                                /* ROM + RAM + battery */
  rom[0x7FD7] = 0x05;                                /* ROM size: 32 KiB */
  rom[0x7FD8] = 0x01;                                /* SRAM size: 2 KiB */
  rom[0x7FD9] = pal ? 0x02 : 0x01; /* region: Europe (PAL) or North America (NTSC) */
  rom[0x7FDA] = 0x00;
  rom[0x7FDB] = 0x00;
  rom[0x7FDC] = 0xFF; /* complement placeholder */
  rom[0x7FDD] = 0xFF;
  rom[0x7FDE] = 0x00; /* checksum placeholder */
  rom[0x7FDF] = 0x00;
  rom[0x7FFC] = 0x00; /* emulation-mode RESET vector -> $8000 */
  rom[0x7FFD] = 0x80;

  uint16_t sum = 0;
  for (size_t i = 0; i < ROM_SIZE; i++) sum = (uint16_t)(sum + rom[i]);
  uint16_t complement = (uint16_t)~sum;
  rom[0x7FDC] = (uint8_t)(complement & 0xFF);
  rom[0x7FDD] = (uint8_t)(complement >> 8);
  rom[0x7FDE] = (uint8_t)(sum & 0xFF);
  rom[0x7FDF] = (uint8_t)(sum >> 8);

  FILE *f = fopen(path, "wb");
  if (!f) return false;
  size_t written = fwrite(rom, 1, ROM_SIZE, f);
  fclose(f);
  return written == ROM_SIZE;
}
