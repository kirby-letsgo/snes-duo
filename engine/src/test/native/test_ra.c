/* sd_ra against a fake RetroAchievements server: login, hashing, game load, unlocks, offline
 * retries, an unlock reply after unload (the local patch), softcore only, an unknown game and
 * logout, on the synthetic test ROM. No network. */
#include "host.h"
#include "md5.h"
#include "rom_builder.h"
#include "sd_ra.h"
#include "snes_bridge.h"
#include "test.h"

#include <rc_error.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>

int sd_test_failures = 0;

#define MAX_REQUESTS 32
#define MAX_EVENTS 64
#define MAX_LOGS 256

struct request {
  uint32_t id;
  char url[256];
  char post[2048];
};

struct event {
  int type;
  uint32_t id;
  int32_t value;
  int32_t value2;
  char text1[128];
  char text2[128];
  char text3[256];
};

static struct request requests[MAX_REQUESTS];
static int request_count;
static struct event events[MAX_EVENTS];
static int event_count;
static char logs[MAX_LOGS][256];
static int log_count;
static uint64_t clock_ms = 1000;
static bool refuse_requests;

static const char LOGIN_OK[] =
    "{\"Success\":true,\"User\":\"tester\",\"Token\":\"tok-5ecret\",\"Score\":120,"
    "\"SoftcoreScore\":0,\"Messages\":0,\"Permissions\":1,\"AccountType\":\"Registered\"}";
static const char PATCH[] =
    "{\"Success\":true,\"GameId\":7001,\"Title\":\"Test Cart\",\"ConsoleId\":3,"
    "\"ImageIconUrl\":\"https://media.retroachievements.org/Images/000001.png\","
    "\"RichPresenceGameId\":7001,\"RichPresencePatch\":\"Display:\\nTesting\","
    "\"Sets\":[{\"AchievementSetId\":1,\"GameId\":7001,\"Title\":null,\"Type\":\"core\","
    "\"ImageIconUrl\":\"https://media.retroachievements.org/Images/000001.png\","
    "\"Achievements\":["
    "{\"ID\":5501,\"Title\":\"Press A\",\"Description\":\"Hold A\",\"Flags\":3,\"Points\":5,"
    "\"MemAddr\":\"0xH0012=128\",\"Author\":\"test\",\"BadgeName\":\"00001\","
    "\"Created\":1,\"Modified\":1},"
    "{\"ID\":5502,\"Title\":\"Press B\",\"Description\":\"Hold B with the save byte set\","
    "\"Flags\":3,\"Points\":10,\"MemAddr\":\"0xH020000=66_0xH0013=128\",\"Author\":\"test\","
    "\"BadgeName\":\"00002\",\"Created\":1,\"Modified\":1}"
    "],\"Leaderboards\":[]}]}";
static const char NO_UNLOCKS[] = "{\"Success\":true,\"Unlocks\":[],\"HardcoreUnlocks\":[]}";
static const char AWARD_5501[] = "{\"Success\":true,\"Score\":125,\"SoftcoreScore\":0,"
                                 "\"AchievementID\":5501,\"AchievementsRemaining\":1}";
static const char AWARD_5502[] = "{\"Success\":true,\"Score\":135,\"SoftcoreScore\":0,"
                                 "\"AchievementID\":5502,\"AchievementsRemaining\":0}";
static const char AWARD_5501_LAST[] = "{\"Success\":true,\"Score\":140,\"SoftcoreScore\":0,"
                                      "\"AchievementID\":5501,\"AchievementsRemaining\":0}";
static const char NOT_FOUND[] =
    "{\"Success\":false,\"Error\":\"Unknown game\",\"Code\":\"not_found\",\"Status\":404}";

static void copy(char *dst, size_t size, const char *src) {
  snprintf(dst, size, "%s", src ? src : "");
}

static bool on_request(void *ctx, uint32_t id, const char *url, const char *post,
                       const char *content_type) {
  (void)ctx;
  (void)content_type;
  if (refuse_requests || request_count == MAX_REQUESTS) return false;
  struct request *r = &requests[request_count++];
  r->id = id;
  copy(r->url, sizeof r->url, url);
  copy(r->post, sizeof r->post, post);
  return true;
}

static void on_event(void *ctx, const struct sd_ra_event *e) {
  (void)ctx;
  if (event_count == MAX_EVENTS) return;
  struct event *out = &events[event_count++];
  out->type = e->type;
  out->id = e->id;
  out->value = e->value;
  out->value2 = e->value2;
  copy(out->text1, sizeof out->text1, e->text1);
  copy(out->text2, sizeof out->text2, e->text2);
  copy(out->text3, sizeof out->text3, e->text3);
}

static void on_log(void *ctx, const char *message) {
  (void)ctx;
  if (log_count < MAX_LOGS) copy(logs[log_count++], sizeof logs[0], message);
}

static uint64_t now(void *ctx) {
  (void)ctx;
  return clock_ms;
}

/* The newest request whose post data contains [needle], or NULL. */
static const struct request *find_request(const char *needle) {
  for (int i = request_count - 1; i >= 0; i--) {
    if (strstr(requests[i].post, needle)) return &requests[i];
  }
  return NULL;
}

static int count_requests(const char *needle) {
  int n = 0;
  for (int i = 0; i < request_count; i++) n += strstr(requests[i].post, needle) != NULL;
  return n;
}

static int count_events(int type) {
  int n = 0;
  for (int i = 0; i < event_count; i++) n += events[i].type == type;
  return n;
}

static const struct event *find_event(int type, uint32_t id) {
  for (int i = event_count - 1; i >= 0; i--) {
    if (events[i].type == type && (id == 0 || events[i].id == id)) return &events[i];
  }
  return NULL;
}

static void reply(const struct request *r, int status, const char *body) {
  CHECK(r != NULL);
  if (r) CHECK(sd_ra_deliver(r->id, status, body, body ? strlen(body) : 0));
}

static void frames(int n, uint32_t buttons) {
  for (int i = 0; i < n; i++) {
    sd_core_run_frame(buttons);
    sd_ra_do_frame();
  }
}

static long read_file(const char *path, uint8_t *buf, size_t cap) {
  FILE *f = fopen(path, "rb");
  if (!f) return -1;
  size_t n = fread(buf, 1, cap, f);
  fclose(f);
  return (long)n;
}

static void md5_hex(const uint8_t *data, size_t size, char out[33]) {
  md5_state_t state;
  md5_byte_t digest[16];
  md5_init(&state);
  md5_append(&state, data, (int)size);
  md5_finish(&state, digest);
  for (int i = 0; i < 16; i++) snprintf(out + 2 * i, 3, "%02x", digest[i]);
}

struct list_count {
  size_t begun;
  int entries;
  int unlocked;
};

static void count_begin(void *ctx, size_t count) { ((struct list_count *)ctx)->begun = count; }

static void count_entry(void *ctx, const struct sd_ra_entry *e) {
  struct list_count *c = ctx;
  c->entries++;
  c->unlocked += e->unlocked;
  CHECK(e->title && e->group && e->badge_url);
}

static void test_login(void) {
  sd_ra_login_password("tester", "pa$$-w0rd");
  const struct request *r = find_request("r=login2");
  CHECK(r && strstr(r->post, "u=tester") && strstr(r->post, "p=pa%24%24-w0rd"));
  CHECK(r && strcmp(r->url, "https://retroachievements.org/dorequest.php") == 0);
  reply(r, 200, LOGIN_OK);
  const struct event *e = find_event(SD_RA_LOGIN_OK, 0);
  CHECK(e && strcmp(e->text1, "tester") == 0 && strcmp(e->text3, "tok-5ecret") == 0);
  CHECK(e && e->value == 120);
  CHECK(sd_ra_logged_in());
  CHECK(!sd_ra_hardcore());
  CHECK(r && !sd_ra_deliver(r->id, 200, LOGIN_OK, strlen(LOGIN_OK))); /* answered already */
}

static void test_hash(const char *dir) {
  static uint8_t rom[0x8000];
  static uint8_t headered[0x8200];
  char path[1024];
  char a[33], b[33], c[33], md5[33];
  snprintf(path, sizeof path, "%s/ra-hash.sfc", dir);
  CHECK(sd_build_test_rom(path, false));
  CHECK(read_file(path, rom, sizeof rom) == (long)sizeof rom);
  memset(headered, 0, 512);
  memcpy(headered + 512, rom, sizeof rom);
  CHECK(sd_ra_hash(rom, sizeof rom, a));
  md5_hex(rom, sizeof rom, md5);
  CHECK(strcmp(a, md5) == 0); /* the MD5 of the ROM */
  CHECK(sd_ra_hash(headered, sizeof headered, b));
  CHECK(strcmp(a, b) == 0); /* a copier header doesn't change it */
  rom[0x100] ^= 0xFF;
  CHECK(sd_ra_hash(rom, sizeof rom, c) && strcmp(a, c) != 0);
  CHECK(!sd_ra_hash(rom, 0, c));
}

static void test_game(const char *dir) {
  static uint8_t rom[0x8000];
  char path[1024], saves[1024], hash[33], m[40];
  snprintf(path, sizeof path, "%s/ra-game.sfc", dir);
  snprintf(saves, sizeof saves, "%s/ra-game-saves", dir);
  mkdir(saves, 0755);
  CHECK(sd_build_test_rom(path, false));
  CHECK(read_file(path, rom, sizeof rom) == (long)sizeof rom);
  CHECK(sd_ra_hash(rom, sizeof rom, hash));
  snprintf(m, sizeof m, "m=%s", hash);
  CHECK(sd_core_load(path, saves));
  sd_ra_attach_memory(true);
  CHECK(sd_ra_load_game_file(path));
  const struct request *sets = find_request("r=achievementsets");
  CHECK(sets && strstr(sets->post, m));
  reply(sets, 200, PATCH);
  reply(find_request("r=startsession"), 200, NO_UNLOCKS);
  /* activation runs inside do_frame (background reads are off); then each achievement must see
   * its condition false before it can trigger */
  frames(3, 0);
  const struct event *loaded = find_event(SD_RA_GAME_LOADED, 7001);
  CHECK(loaded && loaded->value == 2 && loaded->value2 == 0);
  CHECK(loaded && strcmp(loaded->text1, "Test Cart") == 0);
  CHECK(!find_event(SD_RA_UNLOCKED, 5501));
  struct sd_ra_summary s;
  CHECK(sd_ra_summary(&s) && s.game_id == 7001 && s.achievements == 2 && s.points == 15);
  char presence[64];
  CHECK(sd_ra_rich_presence(presence, sizeof presence) > 0 && strcmp(presence, "Testing") == 0);

  frames(3, SD_BTN_A); /* WRAM $12 = JOY1L = $80 */
  const struct event *e = find_event(SD_RA_UNLOCKED, 5501);
  CHECK(e && e->value == 5 && strcmp(e->text1, "Press A") == 0 && e->text3[0] != '\0');
  const struct request *award = find_request("a=5501");
  CHECK(award && strstr(award->post, "r=awardachievement") && strstr(award->post, "h=0"));
  reply(award, 200, AWARD_5501);

  struct list_count c = {0, 0, 0};
  struct sd_ra_list_callbacks lc = {&c, count_begin, count_entry};
  CHECK(sd_ra_list(&lc) == 2 && c.begun == 2 && c.entries == 2 && c.unlocked == 1);
}

static void test_offline_unlock(void) {
  frames(3, SD_BTN_B); /* cart RAM $020000 = $42 and WRAM $13 = JOY1H = $80 */
  CHECK(find_event(SD_RA_UNLOCKED, 5502) != NULL);
  CHECK(count_requests("a=5502") == 1);
  reply(find_request("a=5502"), 503, ""); /* the first retry is immediate */
  CHECK(count_requests("a=5502") == 2);
  reply(find_request("a=5502"), SD_RA_STATUS_RETRYABLE, NULL); /* offline: next try in 1 s */
  CHECK(count_requests("a=5502") == 2);
  frames(1, 0); /* the game keeps running meanwhile */
  CHECK(find_event(SD_RA_DISCONNECTED, 0) != NULL);
  clock_ms += 1000;
  frames(1, 0);
  CHECK(count_requests("a=5502") == 3);
  reply(find_request("a=5502"), 200, AWARD_5502);
  frames(2, 0);
  CHECK(find_event(SD_RA_RECONNECTED, 0) != NULL);
  CHECK(find_event(SD_RA_GAME_COMPLETED, 7001) != NULL); /* AchievementsRemaining 0 */
}

/* The last unlock's reply arrives after the game was unloaded: an offline retry answered after the
 * player quit. With AchievementsRemaining 0, unpatched rcheevos 12.5 dereferenced client->game
 * (NULL by then) and crashed; the local patch in third_party/rcheevos checks it. */
static void test_unload_before_reply(const char *dir) {
  char path[1024];
  snprintf(path, sizeof path, "%s/ra-game.sfc", dir); /* still loaded in the core by test_game */
  sd_ra_unload_game();
  int sets = count_requests("r=achievementsets");
  CHECK(sd_ra_load_game_file(path));
  CHECK(count_requests("r=achievementsets") == sets + 1);
  reply(find_request("r=achievementsets"), 200, PATCH);
  reply(find_request("r=startsession"), 200, NO_UNLOCKS); /* the server knows no unlocks */
  frames(3, 0);
  int awards = count_requests("a=5501");
  frames(3, SD_BTN_A);
  CHECK(count_requests("a=5501") == awards + 1);
  reply(find_request("a=5501"), 503, "");                      /* immediate retry */
  reply(find_request("a=5501"), SD_RA_STATUS_RETRYABLE, NULL); /* next try in 1 s */
  CHECK(count_requests("a=5501") == awards + 2);
  int reconnected = count_events(SD_RA_RECONNECTED);
  sd_ra_unload_game(); /* the player quits while the unlock waits */
  sd_ra_attach_memory(false);
  clock_ms += 1000;
  sd_ra_idle(); /* no game: the retroachievements thread's idle sends the retry */
  CHECK(count_requests("a=5501") == awards + 3);
  reply(find_request("a=5501"), 200, AWARD_5501_LAST); /* must not crash: the game is gone */
  sd_ra_idle();
  CHECK(count_events(SD_RA_RECONNECTED) == reconnected + 1);
}

/* SNES Duo is softcore only: hardcore stayed off through login, load and unlocks, and every
 * session start and unlock told the server so (h=0, never h=1). */
static void test_softcore(void) {
  CHECK(!sd_ra_hardcore());
  int sessions = 0;
  int unlocks = 0;
  for (int i = 0; i < request_count; i++) {
    const char *post = requests[i].post;
    bool counted = strstr(post, "r=startsession") || strstr(post, "r=awardachievement");
    if (!counted) continue;
    sessions += strstr(post, "r=startsession") != NULL;
    unlocks += strstr(post, "r=awardachievement") != NULL;
    CHECK(strstr(post, "h=0") != NULL);
    CHECK(strstr(post, "h=1") == NULL);
  }
  CHECK(sessions == 1 && unlocks == 4); /* 5501 once, 5502 three times (two failed tries) */
  sd_core_reset();
  sd_ra_reset();
  frames(2, 0);
  CHECK(!sd_ra_hardcore()); /* a console reset doesn't change it either */
}

static void test_unknown_game(const char *dir) {
  char path[1024], saves[1024];
  sd_ra_unload_game();
  sd_ra_attach_memory(false);
  sd_core_unload();
  snprintf(path, sizeof path, "%s/ra-unknown.sfc", dir);
  snprintf(saves, sizeof saves, "%s/ra-unknown-saves", dir);
  mkdir(saves, 0755);
  CHECK(sd_build_test_rom(path, true)); /* the PAL build: other bytes, another hash */
  CHECK(sd_core_load(path, saves));
  sd_ra_attach_memory(true);
  int before = count_requests("r=achievementsets");
  CHECK(sd_ra_load_game_file(path));
  CHECK(count_requests("r=achievementsets") == before + 1);
  reply(find_request("r=achievementsets"), 200, NOT_FOUND);
  frames(1, 0);
  const struct event *e = find_event(SD_RA_GAME_FAILED, 0);
  CHECK(e && e->value == RC_NO_GAME_LOADED);
  struct sd_ra_summary s;
  CHECK(!sd_ra_summary(&s));
  sd_ra_unload_game();
  sd_ra_attach_memory(false);
  sd_core_unload();
}

static void test_no_secrets_logged(void) {
  CHECK(log_count > 0); /* verbose logging was on, so this checks every line rcheevos wrote */
  for (int i = 0; i < log_count; i++) {
    CHECK(strstr(logs[i], "pa$$-w0rd") == NULL);
    CHECK(strstr(logs[i], "pa%24%24-w0rd") == NULL);
    CHECK(strstr(logs[i], "tok-5ecret") == NULL);
  }
}

static void test_logout_and_refusal(void) {
  int before = request_count;
  sd_ra_logout();
  CHECK(!sd_ra_logged_in());
  CHECK(request_count == before); /* logging out sends nothing */
  sd_ra_idle();                   /* no game: idle is safe without memory */
  refuse_requests = true;         /* the app couldn't send: the login fails at once */
  sd_ra_login_password("tester", "pa$$-w0rd");
  CHECK(find_event(SD_RA_LOGIN_FAILED, 0) != NULL);
  CHECK(!sd_ra_logged_in());
  refuse_requests = false;
}

int main(int argc, char **argv) {
  if (argc < 2) {
    fprintf(stderr, "usage: test_ra <tmp dir>\n");
    return 2;
  }
  mkdir(argv[1], 0755);
  struct sd_ra_callbacks callbacks = {NULL, on_request, on_event, on_log, SD_RA_LOG_VERBOSE, now};
  CHECK(sd_ra_init(&callbacks, sd_mem));
  CHECK(!sd_ra_hardcore()); /* rcheevos starts in hardcore; init turned it off */
  test_login();
  test_hash(argv[1]);
  test_game(argv[1]);
  test_offline_unlock();
  test_softcore();
  test_unload_before_reply(argv[1]);
  test_unknown_game(argv[1]);
  test_no_secrets_logged();
  test_logout_and_refusal();
  TEST_EXIT("ra");
}
