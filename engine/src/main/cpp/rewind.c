#include "rewind.h"

#include <stdlib.h>
#include <string.h>

#include "lz4.h"

#define SD_REWIND_INITIAL_CHUNKS 256

typedef struct {
  size_t off;
  size_t len;
} chunk;

struct sd_rewind {
  size_t state_size;
  size_t cap;      /* arena bytes (the budget) */
  uint8_t *arena;  /* compressed deltas, used as a ring */
  uint8_t *head;   /* newest snapshot, whole */
  uint8_t *delta;  /* scratch: one uncompressed delta */
  uint8_t *packed; /* scratch: one compressed delta */
  size_t packed_cap;
  bool has_head;
  chunk *chunks; /* deque of deltas, oldest first */
  size_t chunk_cap;
  size_t first;
  size_t n;
  size_t used;
};

static chunk *at(const sd_rewind *r, size_t i) { return &r->chunks[(r->first + i) % r->chunk_cap]; }

static void drop_oldest(sd_rewind *r) {
  r->used -= at(r, 0)->len;
  r->first = (r->first + 1) % r->chunk_cap;
  r->n--;
}

static void drop_deltas(sd_rewind *r) {
  r->first = 0;
  r->n = 0;
  r->used = 0;
}

/* out = a XOR b, n bytes. out may alias a. */
static void xor_bytes(uint8_t *out, const uint8_t *a, const uint8_t *b, size_t n) {
  size_t i = 0;
  for (; i + sizeof(uint64_t) <= n; i += sizeof(uint64_t)) {
    uint64_t x;
    uint64_t y;
    memcpy(&x, a + i, sizeof x);
    memcpy(&y, b + i, sizeof y);
    x ^= y;
    memcpy(out + i, &x, sizeof x);
  }
  for (; i < n; i++) out[i] = a[i] ^ b[i];
}

/* Offset of `len` free contiguous arena bytes, evicting the oldest deltas until they exist.
 * Requires len <= cap. */
static size_t reserve(sd_rewind *r, size_t len) {
  for (;;) {
    if (r->n == 0) return 0;
    const chunk *oldest = at(r, 0);
    const chunk *newest = at(r, r->n - 1);
    size_t end = newest->off + newest->len;
    if (newest->off >= oldest->off) {
      /* Live bytes are [oldest->off, end): free space after them, or before them at 0. */
      if (r->cap - end >= len) return end;
      if (oldest->off >= len) return 0;
    } else if (oldest->off - end >= len) {
      /* Wrapped: live bytes are [oldest->off, cap) and [0, end); free space is between. */
      return end;
    }
    drop_oldest(r);
  }
}

static bool grow_chunks(sd_rewind *r) {
  size_t cap = r->chunk_cap * 2;
  if (cap == 0) return false; /* never: create() allocates the index */
  chunk *grown = malloc(cap * sizeof *grown);
  if (!grown) return false;
  for (size_t i = 0; i < r->n; i++) grown[i] = *at(r, i);
  free(r->chunks);
  r->chunks = grown;
  r->chunk_cap = cap;
  r->first = 0;
  return true;
}

sd_rewind *sd_rewind_create(size_t state_size, size_t budget) {
  if (state_size == 0 || state_size > LZ4_MAX_INPUT_SIZE || budget == 0) return NULL;
  sd_rewind *r = calloc(1, sizeof *r);
  if (!r) return NULL;
  r->state_size = state_size;
  r->cap = budget;
  r->packed_cap = (size_t)LZ4_compressBound((int)state_size);
  r->arena = malloc(budget);
  r->head = malloc(state_size);
  r->delta = malloc(state_size);
  r->packed = malloc(r->packed_cap);
  r->chunk_cap = SD_REWIND_INITIAL_CHUNKS;
  r->chunks = malloc(r->chunk_cap * sizeof *r->chunks);
  if (!r->arena || !r->head || !r->delta || !r->packed || !r->chunks) {
    sd_rewind_destroy(r);
    return NULL;
  }
  return r;
}

void sd_rewind_destroy(sd_rewind *r) {
  if (!r) return;
  free(r->arena);
  free(r->head);
  free(r->delta);
  free(r->packed);
  free(r->chunks);
  free(r);
}

void sd_rewind_push(sd_rewind *r, const uint8_t *state) {
  sd_rewind_push_parts(r, state, r->state_size, NULL);
}

void sd_rewind_push_parts(sd_rewind *r, const uint8_t *first, size_t first_len,
                          const uint8_t *rest) {
  if (first_len > r->state_size) return;
  size_t rest_len = r->state_size - first_len;
  if (!r->has_head) {
    memcpy(r->head, first, first_len);
    if (rest_len) memcpy(r->head + first_len, rest, rest_len);
    r->has_head = true;
    return;
  }
  /* The delta that turns the new head back into the current one. */
  xor_bytes(r->delta, first, r->head, first_len);
  memcpy(r->head, first, first_len);
  if (rest_len) {
    xor_bytes(r->delta + first_len, rest, r->head + first_len, rest_len);
    memcpy(r->head + first_len, rest, rest_len);
  }
  int packed = LZ4_compress_default((const char *)r->delta, (char *)r->packed, (int)r->state_size,
                                    (int)r->packed_cap);
  if (packed <= 0 || (size_t)packed > r->cap) {
    drop_deltas(r); /* history is just the new head */
    return;
  }
  size_t len = (size_t)packed;
  size_t off = reserve(r, len);
  if (r->n == r->chunk_cap && !grow_chunks(r)) {
    if (r->n == 0) return; /* no index at all: keep just the head */
    drop_oldest(r);
  }
  memcpy(r->arena + off, r->packed, len);
  *at(r, r->n) = (chunk){off, len};
  r->n++;
  r->used += len;
}

bool sd_rewind_pop(sd_rewind *r, uint8_t *out) {
  if (!r->has_head) return false;
  memcpy(out, r->head, r->state_size);
  if (r->n == 0) {
    r->has_head = false;
    return true;
  }
  chunk newest = *at(r, r->n - 1);
  r->n--;
  r->used -= newest.len;
  int n = LZ4_decompress_safe((const char *)r->arena + newest.off, (char *)r->delta,
                              (int)newest.len, (int)r->state_size);
  if (n != (int)r->state_size) {
    /* Cannot happen unless memory is corrupted: drop the older history rather than restore it. */
    sd_rewind_clear(r);
    return true;
  }
  xor_bytes(r->head, r->head, r->delta, r->state_size);
  return true;
}

bool sd_rewind_peek(const sd_rewind *r, uint8_t *out) {
  if (!r->has_head) return false;
  memcpy(out, r->head, r->state_size);
  return true;
}

void sd_rewind_clear(sd_rewind *r) {
  r->has_head = false;
  drop_deltas(r);
}

size_t sd_rewind_count(const sd_rewind *r) { return (r->has_head ? 1u : 0u) + r->n; }

size_t sd_rewind_used(const sd_rewind *r) { return r->used; }
