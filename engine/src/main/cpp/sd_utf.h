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

/* Most UTF-16 code units sd_utf8_to_utf16 writes for [bytes] bytes of input. */
#define SD_UTF16_MAX_UNITS(bytes) ((size_t)(bytes))

/* Converts [n] bytes of UTF-8 (text from the network) to UTF-16 for JNI's NewString, which
 * unlike NewStringUTF takes any text: a 4-byte sequence becomes a surrogate pair; malformed,
 * overlong, surrogate-coded or out-of-range input becomes U+FFFD, one per bad byte. [out] must
 * hold SD_UTF16_MAX_UNITS(n) units. Returns the number of units written. */
size_t sd_utf8_to_utf16(const char *in, size_t n, uint16_t *out);

#ifdef __cplusplus
}
#endif
