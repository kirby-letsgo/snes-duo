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
