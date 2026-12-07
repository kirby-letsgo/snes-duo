#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#include "sd_bus.h"

#ifdef __cplusplus
extern "C" {
#endif

struct lua_State;

/* The companion pack's Lua sandbox. One script at a time; call everything from the emulation
 * thread, between frames. Errors never escape: a failing call returns NULL/false with the reason in
 * sd_script_last_error().
 *
 * Differences from stock Lua 5.4 that pack authors see: no io/os/debug/package/coroutine/load*;
 * setmetatable refuses __gc; weak keys are ignored (__mode = "k" keeps keys strong; "v" works);
 * find/match/gmatch/gsub patterns are at most 4 KiB; tostring of a table/function shows a per-load
 * id, not an address, and string.format refuses %p; math.randomseed returns nothing; strings
 * over 256 bytes don't convert to numbers; __call chains stop after 2000 hops. */

#define SD_SCRIPT_WRITE_MAX_PER_CALL 64u
#define SD_SCRIPT_WRITE_MAX_PER_ACTION 256u
#define SD_STORE_MAX_KEYS 64
#define SD_STORE_MAX_KEY_LEN 64u
#define SD_STORE_MAX_STRING 1024u
#define SD_STORE_MAX_BYTES 8192u

/* Pushes values onto [L]: an action's arguments (exactly as many as announced) or one table. */
typedef void (*sd_push_fn)(struct lua_State *L, void *userdata);

/* Where mem.* reads (and WRAM writes go): sd_mem in the app, a fake in tests; [cart_map] is an
 * sd_cart_map. Takes effect immediately and survives loads. */
void sd_script_set_memory(sd_mem_fn mem, int cart_map);

/* Replaces any loaded script with [source] (text only) from pack folder [pack_dir]; runs the top
 * level, then init(). Writes are closed throughout. False on failure (nothing stays loaded). */
bool sd_script_load(const char *source, const char *pack_dir);

/* sd_script_load with [size] bytes of [source] (main.lua's raw bytes; may contain NUL). */
bool sd_script_load_buffer(const char *source, size_t size, const char *pack_dir);

/* update(ui) at emulated frame [frame] (emu.frame()). Its table as malloc'd JSON (free it), or
 * NULL. */
char *sd_script_tick(int64_t frame);

/* actions[name](args...) where [push_args] pushes exactly [nargs] values (at most 16). Writes are
 * open for this call only when [deny_reason] is NULL; otherwise mem.write* returns false and
 * [deny_reason]. Returns the action's table as malloc'd JSON, or NULL when it returned something
 * else (no error) or failed (error set). */
char *sd_script_action(const char *name, sd_push_fn push_args, void *userdata, int nargs,
                       const char *deny_reason);

/* Replaces the global `ui` with the table [push_table] pushes. */
bool sd_script_set_ui(sd_push_fn push_table, void *userdata);

/* Replaces the store with the valid entries of the table [push_table] pushes (invalid ones are
 * dropped); does not count as a change. */
bool sd_script_store_load(sd_push_fn push_table, void *userdata);

/* The store as malloc'd JSON if store.set changed it since the last call (and clears the flag),
 * else NULL. */
char *sd_script_store_take(void);

/* Why the last load/tick/action/set_ui/store_load failed; "" when it didn't. */
const char *sd_script_last_error(void);

void sd_script_unload(void);

bool sd_script_loaded(void);

#ifdef __cplusplus
}
#endif
