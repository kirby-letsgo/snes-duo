/* The RetroAchievements client (rcheevos rc_client, third_party/rcheevos) for SNES Duo: one
 * process-wide client behind one lock. rcheevos makes no network calls: each server call goes to
 * the app (callbacks.request) under an id, and sd_ra_deliver hands the reply back. Memory is read
 * through sd_ra_mem (RetroAchievements' SNES address space on sd_mem) and only inside do_frame and
 * idle, because background reads are off. */
#include "sd_ra.h"

#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include <rc_client.h>
#include <rc_consoles.h>
#include <rc_hash.h>

#include "sd_ra_mem.h"

_Static_assert(SD_RA_LOG_WARN == RC_CLIENT_LOG_LEVEL_WARN, "log level");
_Static_assert(SD_RA_LOG_VERBOSE == RC_CLIENT_LOG_LEVEL_VERBOSE, "log level");
_Static_assert(SD_RA_STATUS_CLIENT_ERROR == RC_API_SERVER_RESPONSE_CLIENT_ERROR, "status");
_Static_assert(SD_RA_STATUS_RETRYABLE == RC_API_SERVER_RESPONSE_RETRYABLE_CLIENT_ERROR, "status");

#define MAX_PENDING 64
#define MAX_ROM_BYTES (16L * 1024L * 1024L)
#define URL_BYTES 512

struct pending {
  uint32_t id;
  rc_client_server_callback_t callback;
  void *data;
};

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static rc_client_t *g_client;
static struct sd_ra_callbacks g_cb;
static sd_mem_fn g_mem;
static bool g_mem_attached;
static struct pending g_pending[MAX_PENDING];
static size_t g_pending_count;
static uint32_t g_next_id = 1;

static void lock(void) { pthread_mutex_lock(&g_lock); }
static void unlock(void) { pthread_mutex_unlock(&g_lock); }

static void emit(int type, uint32_t id, int32_t value, int32_t value2, const char *text1,
                 const char *text2, const char *text3) {
  if (!g_cb.event) return;
  struct sd_ra_event event = {type, id, value, value2, text1, text2, text3};
  g_cb.event(g_cb.ctx, &event);
}

static uint32_t read_memory(uint32_t address, uint8_t *buffer, uint32_t num_bytes,
                            rc_client_t *client) {
  (void)client;
  return g_mem_attached && g_mem ? sd_ra_mem_read(address, buffer, num_bytes, g_mem) : 0;
}

static void fail_now(rc_client_server_callback_t callback, void *data) {
  rc_api_server_response_t response;
  memset(&response, 0, sizeof response);
  response.http_status_code = RC_API_SERVER_RESPONSE_RETRYABLE_CLIENT_ERROR;
  callback(&response, data);
}

static void server_call(const rc_api_request_t *request, rc_client_server_callback_t callback,
                        void *data, rc_client_t *client) {
  (void)client;
  if (!g_cb.request || g_pending_count == MAX_PENDING) {
    fail_now(callback, data);
    return;
  }
  uint32_t id = g_next_id++;
  if (g_next_id == 0) g_next_id = 1;
  size_t slot = g_pending_count++;
  g_pending[slot].id = id;
  g_pending[slot].callback = callback;
  g_pending[slot].data = data;
  if (!g_cb.request(g_cb.ctx, id, request->url, request->post_data, request->content_type)) {
    g_pending_count--; /* the newest entry is still last: nothing ran in between */
    fail_now(callback, data);
  }
}

static void log_message(const char *message, const rc_client_t *client) {
  (void)client;
  if (g_cb.log) g_cb.log(g_cb.ctx, message);
}

static rc_clock_t clock_now(const rc_client_t *client) {
  (void)client;
  return (rc_clock_t)g_cb.now_ms(g_cb.ctx);
}

/* The badge of [a]: rcheevos' URL for its colour (unlocked) or grey (locked) image, else one
 * built into [buf]; NULL when neither exists. */
static const char *badge(const rc_client_achievement_t *a, bool unlocked, char *buf, size_t size) {
  const char *url = unlocked ? a->badge_url : a->badge_locked_url;
  if (url) return url;
  int state = unlocked ? RC_CLIENT_ACHIEVEMENT_STATE_UNLOCKED : RC_CLIENT_ACHIEVEMENT_STATE_ACTIVE;
  return rc_client_achievement_get_image_url(a, state, buf, size) == RC_OK ? buf : NULL;
}

static void achievement_event(const rc_client_event_t *e) {
  const rc_client_achievement_t *a = e->achievement;
  char url[URL_BYTES];
  if (!a) {
    if (e->type == RC_CLIENT_EVENT_ACHIEVEMENT_PROGRESS_INDICATOR_HIDE)
      emit(SD_RA_PROGRESS_HIDE, 0, 0, 0, NULL, NULL, NULL);
    return;
  }
  switch (e->type) {
  case RC_CLIENT_EVENT_ACHIEVEMENT_TRIGGERED:
    emit(SD_RA_UNLOCKED, a->id, (int32_t)a->points, 0, a->title, a->description,
         badge(a, true, url, sizeof url));
    break;
  case RC_CLIENT_EVENT_ACHIEVEMENT_CHALLENGE_INDICATOR_SHOW:
    emit(SD_RA_CHALLENGE_SHOW, a->id, 0, 0, a->title, NULL, badge(a, true, url, sizeof url));
    break;
  case RC_CLIENT_EVENT_ACHIEVEMENT_CHALLENGE_INDICATOR_HIDE:
    emit(SD_RA_CHALLENGE_HIDE, a->id, 0, 0, NULL, NULL, NULL);
    break;
  case RC_CLIENT_EVENT_ACHIEVEMENT_PROGRESS_INDICATOR_HIDE:
    emit(SD_RA_PROGRESS_HIDE, a->id, 0, 0, NULL, NULL, NULL);
    break;
  default: /* the progress indicator was shown or updated */
    emit(SD_RA_PROGRESS, a->id, 0, 0, a->title, a->measured_progress,
         badge(a, true, url, sizeof url));
    break;
  }
}

static void on_event(const rc_client_event_t *e, rc_client_t *client) {
  switch (e->type) {
  case RC_CLIENT_EVENT_ACHIEVEMENT_TRIGGERED:
  case RC_CLIENT_EVENT_ACHIEVEMENT_CHALLENGE_INDICATOR_SHOW:
  case RC_CLIENT_EVENT_ACHIEVEMENT_CHALLENGE_INDICATOR_HIDE:
  case RC_CLIENT_EVENT_ACHIEVEMENT_PROGRESS_INDICATOR_SHOW:
  case RC_CLIENT_EVENT_ACHIEVEMENT_PROGRESS_INDICATOR_HIDE:
  case RC_CLIENT_EVENT_ACHIEVEMENT_PROGRESS_INDICATOR_UPDATE:
    achievement_event(e);
    break;
  case RC_CLIENT_EVENT_GAME_COMPLETED: {
    const rc_client_game_t *game = rc_client_get_game_info(client);
    emit(SD_RA_GAME_COMPLETED, game ? game->id : 0, 0, 0, game ? game->title : NULL, NULL, NULL);
    break;
  }
  case RC_CLIENT_EVENT_SERVER_ERROR:
    if (e->server_error)
      emit(SD_RA_SERVER_ERROR, e->server_error->related_id, e->server_error->result, 0,
           e->server_error->api, e->server_error->error_message, NULL);
    break;
  case RC_CLIENT_EVENT_DISCONNECTED:
    emit(SD_RA_DISCONNECTED, 0, 0, 0, NULL, NULL, NULL);
    break;
  case RC_CLIENT_EVENT_RECONNECTED:
    emit(SD_RA_RECONNECTED, 0, 0, 0, NULL, NULL, NULL);
    break;
  default: /* leaderboard events need hardcore (never on); subset completion isn't shown */
    break;
  }
}

static void login_done(int result, const char *error_message, rc_client_t *client, void *userdata) {
  (void)userdata;
  const rc_client_user_t *user = result == RC_OK ? rc_client_get_user_info(client) : NULL;
  if (user) {
    emit(SD_RA_LOGIN_OK, 0, (int32_t)user->score, 0, user->username, user->display_name,
         user->token);
  } else {
    emit(SD_RA_LOGIN_FAILED, 0, result == RC_OK ? RC_API_FAILURE : result, 0, error_message, NULL,
         NULL);
  }
}

static void load_done(int result, const char *error_message, rc_client_t *client, void *userdata) {
  (void)userdata;
  const rc_client_game_t *game = result == RC_OK ? rc_client_get_game_info(client) : NULL;
  if (!game) {
    emit(SD_RA_GAME_FAILED, 0, result == RC_OK ? RC_NO_GAME_LOADED : result, 0, error_message, NULL,
         NULL);
    return;
  }
  rc_client_user_game_summary_t summary;
  rc_client_get_user_game_summary(client, &summary);
  emit(SD_RA_GAME_LOADED, game->id, (int32_t)summary.num_core_achievements,
       (int32_t)summary.num_unlocked_achievements, game->title, NULL, game->badge_url);
}

bool sd_ra_init(const struct sd_ra_callbacks *callbacks, sd_mem_fn mem) {
  lock();
  if (!g_client) {
    g_cb = *callbacks;
    g_mem = mem;
    g_client = rc_client_create(read_memory, server_call);
    if (g_client) {
      rc_client_set_event_handler(g_client, on_event);
      rc_client_set_allow_background_memory_reads(g_client, 0);
      rc_client_set_hardcore_enabled(g_client, 0); /* softcore only */
      if (g_cb.log) rc_client_enable_logging(g_client, g_cb.log_level, log_message);
      if (g_cb.now_ms) rc_client_set_get_time_millisecs_function(g_client, clock_now);
    }
  }
  bool ok = g_client != NULL;
  unlock();
  return ok;
}

bool sd_ra_hardcore(void) {
  lock();
  bool on = g_client && rc_client_get_hardcore_enabled(g_client);
  unlock();
  return on;
}

void sd_ra_login_password(const char *user, const char *password) {
  lock();
  if (g_client) rc_client_begin_login_with_password(g_client, user, password, login_done, NULL);
  unlock();
}

void sd_ra_login_token(const char *user, const char *token) {
  lock();
  if (g_client) rc_client_begin_login_with_token(g_client, user, token, login_done, NULL);
  unlock();
}

void sd_ra_logout(void) {
  lock();
  if (g_client) rc_client_logout(g_client);
  unlock();
}

bool sd_ra_logged_in(void) {
  lock();
  bool in = g_client && rc_client_get_user_info(g_client) != NULL;
  unlock();
  return in;
}

bool sd_ra_hash(const uint8_t *rom, size_t size, char out[33]) {
  if (!rom || size == 0) return false;
  rc_hash_iterator_t iterator;
  rc_hash_initialize_iterator(&iterator, "game.sfc", rom, size);
  int ok = rc_hash_generate(out, RC_CONSOLE_SUPER_NINTENDO, &iterator);
  rc_hash_destroy_iterator(&iterator);
  return ok != 0;
}

bool sd_ra_load_game(const uint8_t *rom, size_t size) {
  char hash[33];
  if (!sd_ra_hash(rom, size, hash)) return false;
  lock();
  bool ok = g_client != NULL;
  if (ok) {
    rc_client_set_hardcore_enabled(g_client, 0); /* softcore only, whatever happened before */
    rc_client_begin_load_game(g_client, hash, load_done, NULL);
  }
  unlock();
  return ok;
}

bool sd_ra_load_game_file(const char *path) {
  FILE *f = fopen(path, "rb");
  if (!f) return false;
  long size = fseek(f, 0, SEEK_END) == 0 ? ftell(f) : -1;
  uint8_t *rom = size > 0 && size <= MAX_ROM_BYTES ? malloc((size_t)size) : NULL;
  bool whole = rom && fseek(f, 0, SEEK_SET) == 0 && fread(rom, 1, (size_t)size, f) == (size_t)size;
  fclose(f);
  bool ok = whole && sd_ra_load_game(rom, (size_t)size);
  free(rom);
  return ok;
}

void sd_ra_unload_game(void) {
  lock();
  if (g_client) rc_client_unload_game(g_client);
  unlock();
}

bool sd_ra_deliver(uint32_t id, int http_status, const char *body, size_t body_length) {
  lock();
  size_t i = 0;
  while (i < g_pending_count && g_pending[i].id != id) i++;
  bool found = i < g_pending_count;
  if (found) {
    struct pending call = g_pending[i];
    g_pending[i] = g_pending[--g_pending_count];
    rc_api_server_response_t response;
    memset(&response, 0, sizeof response);
    response.http_status_code = http_status;
    char *copy = malloc(body_length + 1); /* rcheevos parses a NUL-terminated body */
    if (copy) {
      if (body_length) memcpy(copy, body, body_length);
      copy[body_length] = '\0';
      response.body = copy;
      response.body_length = body_length;
    } else {
      response.http_status_code = RC_API_SERVER_RESPONSE_RETRYABLE_CLIENT_ERROR;
    }
    call.callback(&response, call.data);
    free(copy);
  }
  unlock();
  return found;
}

void sd_ra_attach_memory(bool attached) {
  lock();
  g_mem_attached = attached;
  unlock();
}

void sd_ra_do_frame(void) {
  lock();
  if (g_client && g_mem_attached) rc_client_do_frame(g_client);
  unlock();
}

void sd_ra_idle(void) {
  lock();
  /* Without memory, only while no game is loading or loaded: a queued activation reads memory. */
  if (g_client &&
      (g_mem_attached || rc_client_get_load_game_state(g_client) == RC_CLIENT_LOAD_GAME_STATE_NONE))
    rc_client_idle(g_client);
  unlock();
}

void sd_ra_reset(void) {
  lock();
  if (g_client) rc_client_reset(g_client);
  unlock();
}

size_t sd_ra_rich_presence(char *buf, size_t size) {
  if (size == 0) return 0;
  buf[0] = '\0';
  lock();
  size_t n = g_client ? rc_client_get_rich_presence_message(g_client, buf, size) : 0;
  unlock();
  return n;
}

bool sd_ra_summary(struct sd_ra_summary *out) {
  memset(out, 0, sizeof *out);
  lock();
  const rc_client_game_t *game = g_client ? rc_client_get_game_info(g_client) : NULL;
  if (game && game->id) {
    rc_client_user_game_summary_t s;
    rc_client_get_user_game_summary(g_client, &s);
    out->game_id = game->id;
    out->achievements = s.num_core_achievements;
    out->unlocked = s.num_unlocked_achievements;
    out->points = s.points_core;
    out->points_unlocked = s.points_unlocked;
  }
  unlock();
  return out->game_id != 0;
}

static void list_bucket(const rc_client_achievement_bucket_t *bucket,
                        const struct sd_ra_list_callbacks *callbacks) {
  char url[URL_BYTES];
  for (uint32_t i = 0; i < bucket->num_achievements; i++) {
    const rc_client_achievement_t *a = bucket->achievements[i];
    bool unlocked = a->state == RC_CLIENT_ACHIEVEMENT_STATE_UNLOCKED;
    struct sd_ra_entry entry = {a->id,
                                a->points,
                                unlocked,
                                a->measured_percent,
                                a->title,
                                a->description,
                                a->measured_progress,
                                badge(a, unlocked, url, sizeof url),
                                bucket->label};
    callbacks->entry(callbacks->ctx, &entry);
  }
}

size_t sd_ra_list(const struct sd_ra_list_callbacks *callbacks) {
  size_t count = 0;
  lock();
  rc_client_achievement_list_t *list =
      g_client ? rc_client_create_achievement_list(g_client, RC_CLIENT_ACHIEVEMENT_CATEGORY_CORE,
                                                   RC_CLIENT_ACHIEVEMENT_LIST_GROUPING_PROGRESS)
               : NULL;
  if (list) {
    for (uint32_t b = 0; b < list->num_buckets; b++) count += list->buckets[b].num_achievements;
    if (callbacks->begin) callbacks->begin(callbacks->ctx, count);
    for (uint32_t b = 0; b < list->num_buckets; b++) list_bucket(&list->buckets[b], callbacks);
    rc_client_destroy_achievement_list(list);
  }
  unlock();
  return count;
}

size_t sd_ra_user_agent_clause(char *buf, size_t size) {
  /* rcheevos only reads the client for external clients, which this build doesn't have. */
  return rc_client_get_user_agent_clause(g_client, buf, size);
}
