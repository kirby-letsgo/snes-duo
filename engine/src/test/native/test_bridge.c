#include "snes_bridge.h"
#include "test.h"

int sd_test_failures = 0;

int main(void) {
  size_t size = 0;
  CHECK(sd_wram(&size) != NULL);
  CHECK(size == 128 * 1024);
  size_t sram_size = 1;
  CHECK(sd_sram(&sram_size) == NULL);
  CHECK(sram_size == 0);
  TEST_EXIT("bridge");
}
