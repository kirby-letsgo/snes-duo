#include "snes_bridge.h"
#include "test.h"

int sd_test_failures = 0;

int main(void) {
  size_t size = 0;
  CHECK(sd_wram(&size) != NULL);
  CHECK(size == 128 * 1024);
  TEST_EXIT("bridge");
}
