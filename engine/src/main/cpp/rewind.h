#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Rewind history: a ring of fixed-size snapshots kept as XOR deltas compressed with LZ4.
 *
 * The newest snapshot is held whole (the "head"). Each older snapshot is stored as the LZ4 of
 * (newer XOR older), so stepping back is one decompress + XOR into the head, and the oldest
 * snapshot can be dropped at any time without touching the others: no keyframes are needed.
 * Compressed deltas live in one arena of `budget` bytes; pushing evicts the oldest deltas until
 * the new one fits. The head plus two scratch buffers (about 3 * state_size) are allocated on top
 * of the budget.
 *
 * Not thread-safe; pure C with no emulator dependency (tested on synthetic buffers). */
typedef struct sd_rewind sd_rewind;

/* NULL if state_size or budget is 0, or on allocation failure. */
sd_rewind *sd_rewind_create(size_t state_size, size_t budget);
void sd_rewind_destroy(sd_rewind *r);

/* Adds `state` (state_size bytes) as the newest snapshot, evicting the oldest as needed. If its
 * compressed delta alone exceeds the budget, all older history is dropped and only `state` is
 * kept. */
void sd_rewind_push(sd_rewind *r, const uint8_t *state);

/* sd_rewind_push of a snapshot given in two pieces: its first `first_len` bytes, then the other
 * state_size - first_len bytes at `rest` (unused when that is 0). Saves the caller from joining
 * them first. Ignored if first_len > state_size. */
void sd_rewind_push_parts(sd_rewind *r, const uint8_t *first, size_t first_len,
                          const uint8_t *rest);

/* Copies the newest snapshot into `out` (state_size bytes) and removes it. False when empty. */
bool sd_rewind_pop(sd_rewind *r, uint8_t *out);

/* Copies the newest snapshot into `out` without removing it. False when empty. */
bool sd_rewind_peek(const sd_rewind *r, uint8_t *out);

void sd_rewind_clear(sd_rewind *r);

/* Snapshots held, including the head. */
size_t sd_rewind_count(const sd_rewind *r);

/* Arena bytes used by compressed deltas (never more than the budget). */
size_t sd_rewind_used(const sd_rewind *r);

#ifdef __cplusplus
}
#endif
