#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

#include "pack_script.h"
#include "sd_bus.h"
#include "test.h"

/* Fake memory for the script tests: 128 KiB WRAM, up to 8 KiB cart RAM, up to 2 KiB SA-1 I-RAM. */
extern uint8_t fx_wram[0x20000];
extern uint8_t fx_cart[0x2000];
extern uint8_t fx_iram[0x800];

/* Zeroes the memory and sets the cart RAM / I-RAM sizes (0 = the cartridge has none). */
void fx_reset(size_t cart_size, size_t iram_size);

/* Loads [source] as main.lua (pack folder [pack_dir], or "." when NULL) with fake memory mapped as
 * [cart_map]. Prints the error and returns false on failure. */
bool fx_load(const char *source, int cart_map, const char *pack_dir);

/* update() at [frame]; its JSON in a static buffer (valid until the next fx_ call), or NULL. */
const char *fx_tick(int64_t frame);

/* actions[name]() without arguments; writes may happen when [deny] is NULL. JSON or NULL. */
const char *fx_action(const char *name, const char *deny);

/* Loads `function update() return { r = { <exprs> } } end` and ticks once at frame 0. */
const char *fx_eval(const char *exprs, int cart_map);

#define CHECK_JSON(actual, expected)                                                               \
  do {                                                                                             \
    const char *got_ = (actual);                                                                   \
    if (!got_ || strcmp(got_, (expected)) != 0) {                                                  \
      fprintf(stderr, "%s:%d: got %s, want %s (error: %s)\n", __FILE__, __LINE__,                  \
              got_ ? got_ : "(null)", (expected), sd_script_last_error());                         \
      sd_test_failures++;                                                                          \
    }                                                                                              \
  } while (0)

#define CHECK_ERROR_HAS(text)                                                                      \
  do {                                                                                             \
    if (!strstr(sd_script_last_error(), (text))) {                                                 \
      fprintf(stderr, "%s:%d: error '%s' lacks '%s'\n", __FILE__, __LINE__,                        \
              sd_script_last_error(), (text));                                                     \
      sd_test_failures++;                                                                          \
    }                                                                                              \
  } while (0)
