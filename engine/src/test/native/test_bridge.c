#include "snes_bridge.h"
#include "test.h"

int sd_test_failures = 0;

static void check_absent(int region) {
  size_t size = 1;
  CHECK(sd_mem(region, &size) == NULL);
  CHECK(size == 0);
}

int main(void) {
  size_t size = 0;
  CHECK(sd_wram(&size) != NULL);
  CHECK(size == 128 * 1024);
  size_t mem_size = 0;
  CHECK(sd_mem(SD_MEM_WRAM, &mem_size) == sd_wram(&size));
  CHECK(mem_size == 128 * 1024);

  /* No cartridge loaded: no cartridge RAM, no SA-1. */
  size_t sram_size = 1;
  CHECK(sd_sram(&sram_size) == NULL);
  CHECK(sram_size == 0);
  check_absent(SD_MEM_CART_RAM);
  check_absent(SD_MEM_SA1_IRAM);

  /* Unknown regions. */
  check_absent(-1);
  check_absent(SD_MEM_SA1_IRAM + 1);
  TEST_EXIT("bridge");
}
