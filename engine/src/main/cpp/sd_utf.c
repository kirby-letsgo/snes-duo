#include "sd_utf.h"

static size_t put(char *out, size_t at, uint32_t cp) {
  unsigned char *o = (unsigned char *)out + at;
  if (cp < 0x80u) {
    o[0] = (unsigned char)cp;
    return 1;
  }
  if (cp < 0x800u) {
    o[0] = (unsigned char)(0xC0u | (cp >> 6));
    o[1] = (unsigned char)(0x80u | (cp & 0x3Fu));
    return 2;
  }
  if (cp < 0x10000u) {
    o[0] = (unsigned char)(0xE0u | (cp >> 12));
    o[1] = (unsigned char)(0x80u | ((cp >> 6) & 0x3Fu));
    o[2] = (unsigned char)(0x80u | (cp & 0x3Fu));
    return 3;
  }
  o[0] = (unsigned char)(0xF0u | (cp >> 18));
  o[1] = (unsigned char)(0x80u | ((cp >> 12) & 0x3Fu));
  o[2] = (unsigned char)(0x80u | ((cp >> 6) & 0x3Fu));
  o[3] = (unsigned char)(0x80u | (cp & 0x3Fu));
  return 4;
}

size_t sd_utf16_to_utf8(const uint16_t *in, size_t n, char *out) {
  size_t len = 0;
  for (size_t i = 0; i < n; i++) {
    uint32_t u = in[i];
    if (u >= 0xD800u && u <= 0xDBFFu && i + 1 < n && in[i + 1] >= 0xDC00u && in[i + 1] <= 0xDFFFu) {
      uint32_t cp = 0x10000u + ((u - 0xD800u) << 10) + (in[i + 1] - 0xDC00u);
      len += put(out, len, cp); /* 4 bytes for 2 units: within 3 per unit */
      i++;
    } else if (u >= 0xD800u && u <= 0xDFFFu) {
      len += put(out, len, 0xFFFDu);
    } else {
      len += put(out, len, u);
    }
  }
  return len;
}

/* Length of the well-formed UTF-8 sequence at [s] ([n] bytes left) with its code point in *cp;
 * 0 when it is malformed. */
static size_t utf8_sequence(const unsigned char *s, size_t n, uint32_t *cp) {
  unsigned char b = s[0];
  size_t len;
  uint32_t min;
  if (b < 0x80) {
    *cp = b;
    return 1;
  }
  if (b >= 0xC2 && b <= 0xDF) {
    len = 2;
    *cp = b & 0x1Fu;
    min = 0x80;
  } else if (b >= 0xE0 && b <= 0xEF) {
    len = 3;
    *cp = b & 0x0Fu;
    min = 0x800;
  } else if (b >= 0xF0 && b <= 0xF4) {
    len = 4;
    *cp = b & 0x07u;
    min = 0x10000;
  } else {
    return 0;
  }
  if (len > n) return 0;
  for (size_t i = 1; i < len; i++) {
    if ((s[i] & 0xC0u) != 0x80u) return 0;
    *cp = (*cp << 6) | (s[i] & 0x3Fu);
  }
  if (*cp < min || *cp > 0x10FFFFu || (*cp >= 0xD800u && *cp <= 0xDFFFu)) return 0;
  return len;
}

size_t sd_utf8_to_utf16(const char *in, size_t n, uint16_t *out) {
  const unsigned char *s = (const unsigned char *)in;
  size_t i = 0;
  size_t w = 0;
  while (i < n) {
    uint32_t cp = 0;
    size_t len = utf8_sequence(s + i, n - i, &cp);
    if (len == 0) {
      out[w++] = 0xFFFDu;
      i++;
      continue;
    }
    i += len;
    if (cp >= 0x10000u) {
      cp -= 0x10000u;
      out[w++] = (uint16_t)(0xD800u | (cp >> 10));
      out[w++] = (uint16_t)(0xDC00u | (cp & 0x3FFu));
    } else {
      out[w++] = (uint16_t)cp;
    }
  }
  return w;
}
