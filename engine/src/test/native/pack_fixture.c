#include "pack_fixture.h"

#include <stdlib.h>
#include <string.h>

char *pf_read_file(const char *path, size_t *size) {
  FILE *f = fopen(path, "rb");
  if (!f) return NULL;
  if (fseek(f, 0, SEEK_END) != 0) {
    fclose(f);
    return NULL;
  }
  long n = ftell(f);
  char *buf = n >= 0 && fseek(f, 0, SEEK_SET) == 0 ? malloc((size_t)n + 1) : NULL;
  if (!buf || fread(buf, 1, (size_t)n, f) != (size_t)n) {
    free(buf);
    fclose(f);
    return NULL;
  }
  fclose(f);
  buf[n] = '\0';
  if (size) *size = (size_t)n;
  return buf;
}

bool pf_load(const char *packs_dir, const char *id, int cart_map) {
  char dir[1024];
  char path[1100];
  snprintf(dir, sizeof(dir), "%s/%s", packs_dir, id);
  snprintf(path, sizeof(path), "%s/main.lua", dir);
  char *source = pf_read_file(path, NULL);
  if (!source) {
    fprintf(stderr, "can't read %s\n", path);
    return false;
  }
  bool ok = fx_load(source, cart_map, dir);
  free(source);
  return ok;
}

/* ---- a tiny JSON walker: enough for update()'s output ---------------------------------------- */

static const char *ws(const char *p) {
  while (p && (*p == ' ' || *p == '\n' || *p == '\t' || *p == '\r')) p++;
  return p;
}

/* p at '"'; the character after the closing quote, or NULL. */
static const char *skip_string(const char *p) {
  p++;
  while (*p && *p != '"') {
    if (*p == '\\' && p[1]) p++;
    p++;
  }
  return *p ? p + 1 : NULL;
}

static const char *skip_value(const char *p);

static const char *skip_container(const char *p) {
  char close = *p == '{' ? '}' : ']';
  p = ws(p + 1);
  if (*p == close) return p + 1;
  for (;;) {
    if (close == '}') {
      p = ws(p);
      if (*p != '"') return NULL;
      p = ws(skip_string(p));
      if (!p || *p != ':') return NULL;
      p++;
    }
    p = ws(skip_value(p));
    if (!p) return NULL;
    if (*p == ',') {
      p++;
      continue;
    }
    return *p == close ? p + 1 : NULL;
  }
}

static const char *skip_value(const char *p) {
  p = ws(p);
  if (!p || !*p) return NULL;
  if (*p == '"') return skip_string(p);
  if (*p == '{' || *p == '[') return skip_container(p);
  while (*p && *p != ',' && *p != '}' && *p != ']') p++; /* number, true, false, null */
  return p;
}

static const char *member(const char *p, const char *key, size_t klen) {
  p = ws(p);
  if (!p || *p != '{') return NULL;
  p = ws(p + 1);
  while (p && *p == '"') {
    const char *k = p + 1;
    const char *end = skip_string(p);
    if (!end) return NULL;
    size_t len = (size_t)(end - 1 - k);
    p = ws(end);
    if (*p != ':') return NULL;
    p = ws(p + 1);
    if (len == klen && strncmp(k, key, klen) == 0) return p;
    p = ws(skip_value(p));
    if (!p || *p != ',') return NULL;
    p = ws(p + 1);
  }
  return NULL;
}

static const char *element(const char *p, long index) {
  p = ws(p);
  if (!p || *p != '[') return NULL;
  p = ws(p + 1);
  if (*p == ']') return NULL;
  for (long i = 0;; i++) {
    if (i == index) return p;
    p = ws(skip_value(p));
    if (!p || *p != ',') return NULL;
    p = ws(p + 1);
  }
}

static const char *locate(const char *json, const char *path) {
  const char *p = json;
  const char *s = path;
  while (p && *s) {
    if (*s == '.') {
      s++;
    } else if (*s == '[') {
      char *end = NULL;
      long index = strtol(s + 1, &end, 10);
      if (!end || *end != ']') return NULL;
      p = element(p, index);
      s = end + 1;
    } else {
      size_t n = strcspn(s, ".[");
      p = member(p, s, n);
      s += n;
    }
  }
  return p ? ws(p) : NULL;
}

bool pf_json_get(const char *json, const char *path, char *out, size_t size) {
  if (!json) return false;
  const char *p = locate(json, path);
  const char *end = p ? skip_value(p) : NULL;
  if (!end) return false;
  if (*p == '"') {
    p++;
    end--;
  }
  size_t len = (size_t)(end - p);
  if (len >= size) return false;
  memcpy(out, p, len);
  out[len] = '\0';
  return true;
}

int pf_json_len(const char *json, const char *path) {
  if (!json) return -1;
  const char *p = locate(json, path);
  if (!p || (*p != '[' && *p != '{')) return -1;
  bool object = *p == '{';
  char close = object ? '}' : ']';
  p = ws(p + 1);
  if (*p == close) return 0;
  int n = 0;
  for (;;) {
    if (object) {
      p = ws(skip_string(p));
      if (!p || *p != ':') return -1;
      p++;
    }
    p = ws(skip_value(p));
    if (!p) return -1;
    n++;
    if (*p != ',') return *p == close ? n : -1;
    p = ws(p + 1);
  }
}

void pf_check(const char *file, int line, const char *json, const char *path, const char *want) {
  char got[4096];
  if (!pf_json_get(json, path, got, sizeof(got))) {
    fprintf(stderr, "%s:%d: %s missing (error: %s)\n", file, line, path, sd_script_last_error());
    sd_test_failures++;
  } else if (strcmp(got, want) != 0) {
    fprintf(stderr, "%s:%d: %s = %s, want %s\n", file, line, path, got, want);
    sd_test_failures++;
  }
}

void pf_check_len(const char *file, int line, const char *json, const char *path, int want) {
  int got = pf_json_len(json, path);
  if (got != want) {
    fprintf(stderr, "%s:%d: len(%s) = %d, want %d (error: %s)\n", file, line, path, got, want,
            sd_script_last_error());
    sd_test_failures++;
  }
}

void pf_w8(uint32_t bus, unsigned value) {
  if (bus < 0x7E0000u || bus > 0x7FFFFFu) { /* a test bug: only WRAM is written this way */
    fprintf(stderr, "pf_w8: $%06X is not WRAM ($7E0000-$7FFFFF)\n", (unsigned)bus);
    sd_test_failures++;
    return;
  }
  fx_wram[bus - 0x7E0000u] = (uint8_t)value;
}

void pf_w16(uint32_t bus, unsigned value) {
  pf_w8(bus, value & 0xFFu);
  pf_w8(bus + 1, (value >> 8) & 0xFFu);
}

void pf_w24(uint32_t bus, unsigned value) {
  pf_w16(bus, value & 0xFFFFu);
  pf_w8(bus + 2, (value >> 16) & 0xFFu);
}
