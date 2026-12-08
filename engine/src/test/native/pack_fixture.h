#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#include "script_fixture.h"

/* Bundled-pack tests: load packs/<id>/main.lua (modules from that folder) against the fake memory
 * of script_fixture, then check update()'s JSON by path. Key order in that JSON is random (Lua's
 * hash seeds), so never compare whole strings. */

/* malloc'd contents of the file at [path] (NUL-terminated; *size without the NUL), or NULL. */
char *pf_read_file(const char *path, size_t *size);

/* Loads <packs_dir>/<id>/main.lua with the fake memory mapped as [cart_map]; false on failure. */
bool pf_load(const char *packs_dir, const char *id, int cart_map);

/* Copies the raw text of the JSON value at [path] ("party[1].hp", "ui.navigate") into [out]: a
 * string without its quotes (escapes kept as written), a number, true/false/null, or the
 * object/array text. False when it isn't there or doesn't fit. */
bool pf_json_get(const char *json, const char *path, char *out, size_t size);

/* Elements of the array or members of the object at [path] (0 for [] or {}), or -1. */
int pf_json_len(const char *json, const char *path);

void pf_check(const char *file, int line, const char *json, const char *path, const char *want);
void pf_check_len(const char *file, int line, const char *json, const char *path, int want);

#define CHECK_PATH(json, path, want) pf_check(__FILE__, __LINE__, (json), (path), (want))
#define CHECK_LEN(json, path, want) pf_check_len(__FILE__, __LINE__, (json), (path), (want))

/* Little-endian stores into the fake WRAM by bus address ($7E0000-$7FFFFF); anything else counts as
 * a test failure. */
void pf_w8(uint32_t bus, unsigned value);
void pf_w16(uint32_t bus, unsigned value);
void pf_w24(uint32_t bus, unsigned value);
