#include "rom_builder.h"

#include <stdint.h>
#include <stdio.h>
#include <string.h>

#define ROM_SIZE 0x8000

/* Header fields at their LoROM ($00:FFB0-FFDF) offsets in a 32 KiB image. */
typedef struct {
  const char *title; /* up to 21 characters */
  uint8_t map_mode;  /* $FFD5 */
  uint8_t type;      /* $FFD6 */
  uint8_t ram_size;  /* $FFD8: 1 KiB << n */
  uint8_t region;    /* $FFD9 */
  int expansion_ram; /* -1: no extended header; else $FFBD (1 KiB << n) with $FFDA = $33 */
} cart_header;

static bool write_rom(const char *path, const uint8_t *code, size_t code_size,
                      const cart_header *h) {
  static uint8_t rom[ROM_SIZE];
  memset(rom, 0xEA, sizeof rom); /* NOP */
  memcpy(rom, code, code_size);  /* bank $00:8000 */

  memset(&rom[0x7FC0], ' ', 21);
  memcpy(&rom[0x7FC0], h->title, strlen(h->title) < 21 ? strlen(h->title) : 21);
  rom[0x7FD5] = h->map_mode;
  rom[0x7FD6] = h->type;
  rom[0x7FD7] = 0x05; /* ROM size: 32 KiB */
  rom[0x7FD8] = h->ram_size;
  rom[0x7FD9] = h->region;
  rom[0x7FDA] = 0x00;
  if (h->expansion_ram >= 0) {
    memset(&rom[0x7FB0], 0x00, 16); /* extended header: maker/game codes left blank */
    rom[0x7FBD] = (uint8_t)h->expansion_ram;
    rom[0x7FDA] = 0x33;
  }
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

bool sd_build_test_rom(const char *path, bool pal) {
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
  const cart_header h = {
      .title = "SNESDUO TEST",
      .map_mode = 0x20,            /* LoROM, SlowROM */
      .type = 0x02,                /* ROM + RAM + battery */
      .ram_size = 0x01,            /* 2 KiB */
      .region = pal ? 0x02 : 0x01, /* Europe (PAL) or North America (NTSC) */
      .expansion_ram = -1,
  };
  return write_rom(path, code, sizeof code, &h);
}

bool sd_build_test_sa1_rom(const char *path) {
  static const uint8_t code[] = {
      0x78,                   /* SEI */
      0xA9, 0xFF,             /* LDA #$FF */
      0x8D, 0x29, 0x22,       /* STA $2229: SIWP, S-CPU may write all I-RAM */
      0xA9, 0x80,             /* LDA #$80 */
      0x8D, 0x26, 0x22,       /* STA $2226: SBWE, S-CPU may write BW-RAM */
      0xA9, 0x5A,             /* LDA #$5A */
      0x8D, 0x00, 0x30,       /* STA $3000: I-RAM */
      0xA9, 0xA5,             /* LDA #$A5 */
      0x8D, 0x00, 0x60,       /* STA $6000: BW-RAM window */
      0xA9, 0xC3,             /* LDA #$C3 */
      0x8F, 0x01, 0x00, 0x40, /* STA $400001: BW-RAM linear */
      0xE6, 0x10,             /* loop: INC $10 */
      0x80, 0xFC,             /* BRA loop */
  };
  const cart_header h = {
      .title = "SNESDUO SA1 TEST",
      .map_mode = 0x23, /* SA-1 */
      .type = 0x35,     /* SA-1 + RAM + battery */
      .ram_size = 0x03, /* 8 KiB BW-RAM */
      .region = 0x01,
      .expansion_ram = -1,
  };
  return write_rom(path, code, sizeof code, &h);
}

bool sd_build_test_superfx_rom(const char *path) {
  static const uint8_t code[] = {
      0x78,                   /* SEI */
      0xA9, 0x33,             /* LDA #$33 */
      0x8F, 0x00, 0x00, 0x70, /* STA $700000: GSU RAM linear */
      0xA9, 0xCC,             /* LDA #$CC */
      0x8D, 0x01, 0x60,       /* STA $6001: GSU RAM window */
      0xA9, 0x99,             /* LDA #$99 */
      0x8F, 0x02, 0x00, 0x71, /* STA $710002: bank $71, mirrored into 64 KiB */
      0xE6, 0x10,             /* loop: INC $10 */
      0x80, 0xFC,             /* BRA loop */
  };
  const cart_header h = {
      .title = "SNESDUO GSU TEST",
      .map_mode = 0x20, /* LoROM (Super FX boards use mode $20) */
      .type = 0x15,     /* GSU + RAM + battery */
      .ram_size = 0x00, /* GSU RAM is sized by the expansion RAM byte instead */
      .region = 0x01,
      .expansion_ram = 0x06, /* 64 KiB */
  };
  return write_rom(path, code, sizeof code, &h);
}
