#include "sd_utf.h"
#include "test.h"

#include <string.h>

int sd_test_failures = 0;

static size_t conv(const char *s, size_t n, uint16_t *out) { return sd_utf8_to_utf16(s, n, out); }

int main(void) {
  uint16_t out[16];
  CHECK(conv("Ab", 2, out) == 2 && out[0] == 'A' && out[1] == 'b');

  /* e-acute (C3 A9), euro (E2 82 AC), U+1F600 (F0 9F 98 80): the last becomes a surrogate pair */
  const char mixed[] = "\xC3\xA9\xE2\x82\xAC\xF0\x9F\x98\x80";
  size_t n = conv(mixed, sizeof mixed - 1, out);
  CHECK(n == 4);
  CHECK(out[0] == 0x00E9 && out[1] == 0x20AC && out[2] == 0xD83D && out[3] == 0xDE00);

  /* malformed input: one U+FFFD per bad byte */
  CHECK(conv("\x80", 1, out) == 1 && out[0] == 0xFFFD);             /* lone continuation */
  CHECK(conv("\xC0\xAF", 2, out) == 2 && out[0] == 0xFFFD);         /* overlong '/' */
  CHECK(conv("\xE2\x82", 2, out) == 2 && out[1] == 0xFFFD);         /* truncated */
  CHECK(conv("\xED\xA0\x80", 3, out) == 3 && out[0] == 0xFFFD);     /* encoded surrogate */
  CHECK(conv("\xF4\x90\x80\x80", 4, out) == 4 && out[0] == 0xFFFD); /* above U+10FFFF */

  /* round trip through sd_utf16_to_utf8 */
  char back[16];
  n = conv(mixed, sizeof mixed - 1, out);
  size_t m = sd_utf16_to_utf8(out, n, back);
  CHECK(m == sizeof mixed - 1 && memcmp(back, mixed, m) == 0);
  TEST_EXIT("utf");
}
