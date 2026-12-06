#pragma once
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Direct pointers into bsnes's memory. Valid while a game is loaded; read/write only on the
 * emulation thread between frames. bsnes's own retro_get_memory_data returns NULL, so these
 * replace it. */

/* Memory regions for sd_mem(). Offsets are into each region's own buffer; mapping SNES bus
 * addresses onto them is the caller's job (documented per region; no translation here). */
enum sd_mem_region {
  /* Work RAM, 128 KiB. Bus $7E:0000-$7F:FFFF -> offsets 0x00000-0x1FFFF; $0000-$1FFF of
   * banks $00-$3F/$80-$BF mirror offsets 0x0000-0x1FFF. */
  SD_MEM_WRAM = 0,

  /* The cartridge's battery-backed / work RAM (what bsnes saves as the .srm), whichever chip
   * owns it; NULL with size 0 when the cartridge has none. "Mirrored to the size" below means
   * offset modulo the RAM size.
   *  - Standard carts (bsnes cartridge.ram):
   *      LoROM (LOROM-RAM): $70-$7D,$F0-$FF:0000-7FFF; LOROM-RAM#A boards (ROM <= 2 MiB) map
   *      $70-$7D,$F0-$FF:0000-FFFF with $8000-$FFFF mirroring $0000-$7FFF.
   *      Offset = (bank-$70)*$8000 + (addr&$7FFF), mirrored to the size (banks $F0-$FF as
   *      $70-$7F).
   *      HiROM (HIROM-RAM): $20-$3F,$A0-$BF:6000-7FFF. Offset = (bank-$20)*$2000 +
   *      (addr-$6000), mirrored to the size (banks $A0-$BF as $20-$3F).
   *  - SA-1 carts (BW-RAM, sa1.bwram): $40-$4F:0000-FFFF linear (offset = (bank-$40)*$10000 +
   *    addr, mirrored to the size); the S-CPU also sees an 8 KiB window at
   *    $00-$3F/$80-$BF:6000-7FFF selecting block BMAPS ($2224) * $2000.
   *  - Super FX carts (GSU RAM, superfx.ram): $70-$71(,$F0-$F1):0000-FFFF linear (offset =
   *    (bank&1)*$10000 + addr, mirrored to the size); the first 8 KiB also appear at
   *    $00-$3F/$80-$BF:6000-7FFF.
   *  - SPC7110 (spc7110.ram), OBC1 (obc1.ram) and Cx4/HitachiDSP (hitachidsp.ram) carts: the
   *    chip's own save RAM, mapped through the chip (see bsnes boards.bml); no formula here
   *    yet. */
  SD_MEM_CART_RAM = 1,

  /* SA-1 internal I-RAM, 2 KiB; NULL with size 0 unless the cartridge has an SA-1.
   * Bus $00-$3F/$80-$BF:3000-37FF -> offsets 0x000-0x7FF (the SA-1 CPU also sees it at
   * $0000-$07FF). */
  SD_MEM_SA1_IRAM = 2,
};

/* Returns the buffer for `region` (an sd_mem_region) and stores its size in *size, or NULL
 * with *size == 0 when the loaded cartridge lacks it or `region` is unknown. */
uint8_t *sd_mem(int region, size_t *size);

/* Same as sd_mem(SD_MEM_WRAM, size). */
uint8_t *sd_wram(size_t *size);

/* Same as sd_mem(SD_MEM_CART_RAM, size). */
uint8_t *sd_sram(size_t *size);

/* Gamepad state (ports 1 and 2) that bsnes's save states omit: ControllerPort::serialize is
 * empty and unserialize reconnects fresh devices. host.c appends these bytes to every save state;
 * capture them right after retro_serialize and restore them right after retro_unserialize.
 * Only the standard Gamepad on ports 1-2 is covered (other devices store zeros and are skipped
 * on load). Covering more devices or fields changes sd_pad_state_size(), and with it the state
 * size, so states saved by older builds would no longer match (only the trailer-less legacy
 * size is accepted besides the current one). */
size_t sd_pad_state_size(void);
void sd_pad_state_save(uint8_t *out);
void sd_pad_state_load(const uint8_t *in);

#ifdef __cplusplus
}
#endif
