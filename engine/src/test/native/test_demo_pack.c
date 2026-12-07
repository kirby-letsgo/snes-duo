/* The companion demo pack (companion/src/test/fixtures/demo-pack) through the real Lua sandbox, the
 * way the app's NativePackScriptHost drives it: main.lua's raw bytes, update() ticks, actions with
 * and without a deny reason, and the store. Argument: the demo pack folder. */
#include <lua.h>
#include <stdlib.h>

#include "script_fixture.h"

int sd_test_failures = 0;

#define SCRATCH 0x1FFFF /* $7F:FFFF, the demo's byte */

static void push_one(lua_State *L, void *ud) {
  (void)ud;
  lua_pushinteger(L, 1);
}

static char *read_file(const char *path, size_t *size) {
  FILE *f = fopen(path, "rb");
  if (!f) return NULL;
  fseek(f, 0, SEEK_END);
  long n = ftell(f);
  fseek(f, 0, SEEK_SET);
  char *data = malloc((size_t)n + 1);
  if (data && fread(data, 1, (size_t)n, f) != (size_t)n) {
    free(data);
    data = NULL;
  }
  fclose(f);
  if (data) data[n] = '\0';
  *size = (size_t)n;
  return data;
}

static void check_has(const char *json, const char *part) {
  if (!json || !strstr(json, part)) {
    fprintf(stderr, "%s lacks %s (error: %s)\n", json ? json : "(null)", part,
            sd_script_last_error());
    sd_test_failures++;
  }
}

static char *poke(const char *deny) { return sd_script_action("poke", push_one, NULL, 1, deny); }

int main(int argc, char **argv) {
  if (argc < 2) {
    fprintf(stderr, "usage: test_demo_pack <demo-pack dir>\n");
    return 2;
  }
  char path[1024];
  snprintf(path, sizeof(path), "%s/main.lua", argv[1]);
  size_t size = 0;
  char *source = read_file(path, &size);
  CHECK(source != NULL);
  if (!source) TEST_EXIT("demo_pack");

  fx_reset(0x2000, 0);
  fx_wram[SCRATCH] = 42;
  fx_load("", SD_CART_LOROM, argv[1]); /* sets the fake memory up */
  CHECK(sd_script_load_buffer(source, size, argv[1]));

  const char *snapshot = fx_tick(120);
  check_has(snapshot, "\"frame\":120");
  check_has(snapshot, "\"level\":42");
  check_has(snapshot, "\"pokes\":0");
  check_has(snapshot, "\"counts\":0");
  check_has(snapshot, "\"name\":\"Apple\"");

  /* Plan 4c refuses every write: the pack says so and nothing changes. */
  char *denied = poke("This pack can't change games");
  check_has(denied, "Not changed: This pack can't change games");
  free(denied);
  CHECK(fx_wram[SCRATCH] == 42);
  CHECK(sd_script_store_take() == NULL);

  /* Count only touches the store, so it works while writes are refused. */
  char *counted = sd_script_action("count", NULL, NULL, 0, "This pack can't change games");
  check_has(counted, "Counted 1");
  free(counted);
  char *counts = sd_script_store_take();
  check_has(counts, "\"counts\":1");
  free(counts);
  check_has(fx_tick(120), "\"counts\":1");

  /* With writes allowed (Plan 4d, after consent) the byte and the store change. */
  char *allowed = poke(NULL);
  check_has(allowed, "Changed WRAM $7FFFFF");
  free(allowed);
  CHECK(fx_wram[SCRATCH] == 43);
  char *store = sd_script_store_take();
  check_has(store, "\"pokes\":1");
  free(store);
  check_has(fx_tick(121), "\"level\":43");

  sd_script_unload();
  sd_script_unload(); /* idempotent, as PackScriptHost.unload() promises */
  CHECK(sd_script_tick(122) == NULL);
  free(source);
  TEST_EXIT("demo_pack");
}
