#include "host.h"
#include "rom_builder.h"
#include "sd_ra_mem.h"
#include "snes_bridge.h"
#include "test.h"

#include <stdio.h>
#include <string.h>
#include <sys/stat.h>

int sd_test_failures = 0;

static uint8_t wram[0x20000];
static uint8_t cart[0x800];
static uint8_t iram[0x800];
static bool has_cart;
static bool has_iram;

static uint8_t *fake_mem(int region, size_t *size) {
  switch (region) {
  case SD_MEM_WRAM:
    *size = sizeof wram;
    return wram;
  case SD_MEM_CART_RAM:
    *size = has_cart ? sizeof cart : 0;
    return has_cart ? cart : NULL;
  case SD_MEM_SA1_IRAM:
    *size = has_iram ? sizeof iram : 0;
    return has_iram ? iram : NULL;
  default:
    *size = 0;
    return NULL;
  }
}

static void test_map(void) {
  uint8_t buf[4];
  wram[0x0010] = 0x11;
  wram[0x1FFFF] = 0x22;
  cart[0] = 0x33;
  cart[0x7FF] = 0x44;
  iram[0] = 0x55;
  iram[0x7FF] = 0x66;
  has_cart = true;
  has_iram = true;
  CHECK(sd_ra_mem_read(0x000010, buf, 1, fake_mem) == 1 && buf[0] == 0x11);
  /* the end of WRAM runs straight into cart RAM, as in rcheevos' map */
  CHECK(sd_ra_mem_read(0x01FFFF, buf, 2, fake_mem) == 2 && buf[0] == 0x22 && buf[1] == 0x33);
  /* cart RAM is only as big as the cart's (2 KiB here) */
  CHECK(sd_ra_mem_read(0x0207FF, buf, 2, fake_mem) == 1 && buf[0] == 0x44);
  CHECK(sd_ra_mem_read(0x09FFFF, buf, 1, fake_mem) == 0);
  CHECK(sd_ra_mem_read(0x0A0000, buf, 1, fake_mem) == 1 && buf[0] == 0x55);
  CHECK(sd_ra_mem_read(0x0A07FF, buf, 2, fake_mem) == 1 && buf[0] == 0x66);
  CHECK(sd_ra_mem_read(0x0A0800, buf, 1, fake_mem) == 0);
  CHECK(sd_ra_mem_read(0xFFFFFFFFu, buf, 4, fake_mem) == 0); /* never wraps round to WRAM */
  has_cart = false;
  has_iram = false;
  CHECK(sd_ra_mem_read(0x01FFFF, buf, 2, fake_mem) == 1);
  CHECK(sd_ra_mem_read(0x020000, buf, 1, fake_mem) == 0);
  CHECK(sd_ra_mem_read(0x0A0000, buf, 1, fake_mem) == 0);
}

/* One byte at RA [address] of the loaded game; 0 (and a failure) when unmapped. */
static uint8_t ra8(uint32_t address) {
  uint8_t b = 0;
  CHECK(sd_ra_mem_read(address, &b, 1, sd_mem) == 1);
  return b;
}

static bool build_lorom(const char *path) { return sd_build_test_rom(path, false); }

static void check_lorom(void) {
  size_t size = 0;
  const uint8_t *w = sd_mem(SD_MEM_WRAM, &size);
  uint8_t b = 0;
  CHECK(w && ra8(0x000010) == w[0x10]);
  CHECK(ra8(0x020000) == 0x42);                        /* battery RAM */
  CHECK(sd_ra_mem_read(0x020800, &b, 1, sd_mem) == 0); /* 2 KiB of it */
  CHECK(sd_ra_mem_read(0x0A0000, &b, 1, sd_mem) == 0); /* no SA-1 */
}

static void check_sa1(void) {
  CHECK(ra8(0x0A0000) == 0x5A); /* I-RAM */
  CHECK(ra8(0x020000) == 0xA5); /* BW-RAM through the $6000 window */
  CHECK(ra8(0x020001) == 0xC3); /* BW-RAM through bank $40 */
}

static void check_superfx(void) {
  CHECK(ra8(0x020000) == 0x33);
  CHECK(ra8(0x020001) == 0xCC);
  CHECK(ra8(0x020002) == 0x99);
}

static void test_cart(const char *dir, const char *name, bool (*build)(const char *),
                      void (*check)(void)) {
  char rom[1024];
  char saves[1024];
  snprintf(rom, sizeof rom, "%s/%s.sfc", dir, name);
  snprintf(saves, sizeof saves, "%s/%s-saves", dir, name);
  mkdir(saves, 0755);
  CHECK(build(rom));
  CHECK(sd_core_load(rom, saves));
  for (int i = 0; i < 10; i++) sd_core_run_frame(0);
  check();
  sd_core_unload();
}

int main(int argc, char **argv) {
  if (argc < 2) {
    fprintf(stderr, "usage: test_ra_mem <tmp dir>\n");
    return 2;
  }
  mkdir(argv[1], 0755);
  test_map();
  test_cart(argv[1], "ra-lorom", build_lorom, check_lorom);
  test_cart(argv[1], "ra-sa1", sd_build_test_sa1_rom, check_sa1);
  test_cart(argv[1], "ra-superfx", sd_build_test_superfx_rom, check_superfx);
  TEST_EXIT("ra_mem");
}
