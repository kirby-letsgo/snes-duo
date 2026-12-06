#pragma once
#include <lua.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

/* Shared by pack_script.c and pack_helpers.c; not part of the public API. */

/* Reads one byte at a bus address through the script's memory map; false when unmapped. */
bool sd_pack_read8(uint32_t addr, uint8_t *out);

/* Charges [units] of C work to the running call's instruction budget; raises a Lua error when it
 * runs out. */
void sd_pack_charge(lua_State *L, size_t units);

/* Registers bcd, bits, text and edge (pack_helpers.c). */
void sd_pack_register_helpers(lua_State *L);
