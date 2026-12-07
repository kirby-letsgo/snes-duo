#include "script_fixture.h"

#include <stdlib.h>

#include "snes_bridge.h"

uint8_t fx_wram[0x20000];
uint8_t fx_cart[0x2000];
uint8_t fx_iram[0x800];
static size_t fx_cart_size;
static size_t fx_iram_size;
static char fx_json[16384];

static uint8_t *fx_mem(int region, size_t *size) {
  switch (region) {
  case SD_MEM_WRAM:
    *size = sizeof(fx_wram);
    return fx_wram;
  case SD_MEM_CART_RAM:
    *size = fx_cart_size;
    return fx_cart_size ? fx_cart : NULL;
  case SD_MEM_SA1_IRAM:
    *size = fx_iram_size;
    return fx_iram_size ? fx_iram : NULL;
  default:
    *size = 0;
    return NULL;
  }
}

void fx_reset(size_t cart_size, size_t iram_size) {
  memset(fx_wram, 0, sizeof(fx_wram));
  memset(fx_cart, 0, sizeof(fx_cart));
  memset(fx_iram, 0, sizeof(fx_iram));
  fx_cart_size = cart_size;
  fx_iram_size = iram_size;
}

bool fx_load(const char *source, int cart_map, const char *pack_dir) {
  sd_script_set_memory(fx_mem, cart_map);
  if (sd_script_load(source, pack_dir ? pack_dir : ".")) return true;
  fprintf(stderr, "load failed: %s\n", sd_script_last_error());
  return false;
}

static const char *keep(char *json) {
  if (!json) return NULL;
  snprintf(fx_json, sizeof(fx_json), "%s", json);
  free(json);
  return fx_json;
}

const char *fx_tick(int64_t frame) { return keep(sd_script_tick(frame)); }

const char *fx_action(const char *name, const char *deny) {
  return keep(sd_script_action(name, NULL, NULL, 0, deny));
}

const char *fx_eval(const char *exprs, int cart_map) {
  static char source[4096];
  snprintf(source, sizeof(source), "function update() return { r = { %s } } end", exprs);
  if (!fx_load(source, cart_map, NULL)) return NULL;
  return fx_tick(0);
}
