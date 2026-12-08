#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#include "sd_bus.h"

#ifdef __cplusplus
extern "C" {
#endif

/* What sd_ra reports through sd_ra_callbacks.event. Values are shared with Kotlin (RaEventType).
 * Strings are valid only during the call. */
enum sd_ra_event_type {
  SD_RA_LOGIN_OK = 1,     /* text1 user name, text2 display name, text3 token, value score */
  SD_RA_LOGIN_FAILED = 2, /* value rcheevos result (rc_error.h), text1 message */
  SD_RA_GAME_LOADED = 3,  /* id game, value core achievements, value2 unlocked, text1 title */
  SD_RA_GAME_FAILED = 4,  /* value result (RC_NO_GAME_LOADED: RA doesn't know it), text1 message */
  SD_RA_UNLOCKED = 5,     /* id achievement, value points, text1 title, text2 description,
                             text3 badge URL */
  SD_RA_CHALLENGE_SHOW = 6, /* id achievement, text1 title, text3 badge URL */
  SD_RA_CHALLENGE_HIDE = 7, /* id achievement */
  SD_RA_PROGRESS = 8,       /* id achievement, text1 title, text2 progress ("3/10"), text3 badge */
  SD_RA_PROGRESS_HIDE = 9,
  /* 10-14: unused. rcheevos 12.5 runs leaderboards only in hardcore, so there are no leaderboard
   * or tracker events in SNES Duo (softcore only). */
  SD_RA_GAME_COMPLETED = 15, /* id game, text1 title */
  SD_RA_SERVER_ERROR = 16,   /* id related object, value result, text1 API, text2 message */
  SD_RA_DISCONNECTED = 17,   /* unlocks are waiting to be sent */
  SD_RA_RECONNECTED = 18,    /* every waiting unlock was sent */
};

/* rcheevos log levels (RC_CLIENT_LOG_LEVEL_*) and reply statuses for "nothing came back"
 * (RC_API_SERVER_RESPONSE_*); sd_ra.c checks they match. */
#define SD_RA_LOG_WARN 2
#define SD_RA_LOG_VERBOSE 4
#define SD_RA_STATUS_CLIENT_ERROR (-1)
#define SD_RA_STATUS_RETRYABLE (-2)

struct sd_ra_event {
  int type;
  uint32_t id;
  int32_t value;
  int32_t value2;
  const char *text1;
  const char *text2;
  const char *text3;
};

struct sd_ra_callbacks {
  void *ctx;
  /* Send POST [post_data] (with [content_type]) to [url], or GET it when post_data is NULL, and
   * later pass the reply to sd_ra_deliver([id], ...) from any thread, never from inside this call.
   * False when it can't be sent: the call then fails at once as retryable. post_data may hold
   * the password or the token: never log it. */
  bool (*request)(void *ctx, uint32_t id, const char *url, const char *post_data,
                  const char *content_type);
  void (*event)(void *ctx, const struct sd_ra_event *event);
  /* rcheevos' log lines at [log_level] and more severe; NULL for none. */
  void (*log)(void *ctx, const char *message);
  int log_level;
  /* Milliseconds from a monotonic clock; NULL uses rcheevos' own. Tests set it. */
  uint64_t (*now_ms)(void *ctx);
};

/* Every function is thread-safe: one lock serialises all calls into rcheevos. Callbacks run on
 * the calling thread with that lock held and must not call sd_ra_* back. Game memory is read
 * only inside sd_ra_do_frame and sd_ra_idle, and only while memory is attached
 * (sd_ra_attach_memory): call those on the emulation thread between frames. */

/* Creates the process-wide client once (later calls keep the first callbacks). SNES Duo is
 * softcore only: hardcore is switched off here (rcheevos would start with it on) and again before
 * every game load, and nothing can switch it on. [mem] reads the loaded game's memory. */
bool sd_ra_init(const struct sd_ra_callbacks *callbacks, sd_mem_fn mem);

/* rcheevos' hardcore flag: always false. For the tests. */
bool sd_ra_hardcore(void);

void sd_ra_login_password(const char *user, const char *password);
void sd_ra_login_token(const char *user, const char *token);
/* Forgets the user and unloads the game. Sends nothing. */
void sd_ra_logout(void);
bool sd_ra_logged_in(void);

/* RetroAchievements' hash of a SNES ROM file's bytes (rhash rc_hash_snes: MD5, without a 512-byte
 * copier header when size % 0x2000 == 512). [out] gets 32 hex digits and a NUL. */
bool sd_ra_hash(const uint8_t *rom, size_t size, char out[33]);
/* Identifies the game by its hash and starts loading its achievements in softcore (hardcore is
 * set off first). SD_RA_GAME_LOADED or _FAILED follows, after the server answers and a frame or
 * idle runs. */
bool sd_ra_load_game(const uint8_t *rom, size_t size);
/* sd_ra_load_game on the file at [path] (at most 16 MiB). */
bool sd_ra_load_game_file(const char *path);
void sd_ra_unload_game(void);

/* Answers request [id]: the HTTP status (or an SD_RA_STATUS_*), and the body. False when [id]
 * isn't waiting (already answered). */
bool sd_ra_deliver(uint32_t id, int http_status, const char *body, size_t body_length);

/* Whether the game's memory may be read now (a game is loaded on the emulation thread). */
void sd_ra_attach_memory(bool attached);
/* After each emulated frame: evaluates achievements and rich presence. */
void sd_ra_do_frame(void);
/* While paused, or with no game: runs rcheevos' scheduled work (retries, pings). Without
 * attached memory it does nothing while a game is loading or loaded. */
void sd_ra_idle(void);
/* After a console reset, or anything that restores older memory (state load, rewind). */
void sd_ra_reset(void);

/* The rich presence text (empty without one). Returns its length. */
size_t sd_ra_rich_presence(char *buf, size_t size);

struct sd_ra_summary {
  uint32_t game_id;
  uint32_t achievements;
  uint32_t unlocked;
  uint32_t points;
  uint32_t points_unlocked;
};
/* False (all zero) unless a game RetroAchievements knows is loaded. */
bool sd_ra_summary(struct sd_ra_summary *out);

struct sd_ra_entry {
  uint32_t id;
  uint32_t points;
  bool unlocked;
  float percent;
  const char *title;
  const char *description;
  const char *progress;
  const char *badge_url;
  const char *group;
};
struct sd_ra_list_callbacks {
  void *ctx;
  void (*begin)(void *ctx, size_t count);
  void (*entry)(void *ctx, const struct sd_ra_entry *entry);
};
/* The core achievements in rcheevos' progress grouping: begin(count), then each entry. Returns the
 * count (0, and no begin, without a game). */
size_t sd_ra_list(const struct sd_ra_list_callbacks *callbacks);

/* "rcheevos/12.5", for the User-Agent. */
size_t sd_ra_user_agent_clause(char *buf, size_t size);

#ifdef __cplusplus
}
#endif
