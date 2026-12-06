#pragma once
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Most bytes sd_utf16_to_utf8 writes for [units] UTF-16 code units. */
#define SD_UTF8_MAX_BYTES(units) ((size_t)(units) * 3u)

/* Converts [n] UTF-16 code units (a Java string's chars) to standard UTF-8, unlike JNI's
 * "modified UTF-8": a surrogate pair becomes one 4-byte sequence, an unpaired surrogate U+FFFD,
 * and U+0000 a single zero byte. [out] must hold SD_UTF8_MAX_BYTES(n) bytes; no terminator is
 * written. Returns the number of bytes written. */
size_t sd_utf16_to_utf8(const uint16_t *in, size_t n, char *out);

#ifdef __cplusplus
}
#endif
