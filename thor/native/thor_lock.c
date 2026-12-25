/* thor/native/thor_lock.c: see thor_lock.h. */
#include "thor_lock.h"

#include <dirent.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/time.h>

#include "../../port/config/config.h"
#include "../../port/game/state_rules.h"
#include "../../port/include/ico_gamestate.h"
#include "../../port/core/region.h"
#include "../../port/input/input.h"
#include "../../port/platform/host_config.h"
#include "../../port/platform/state.h"
#include "../../port/platform/trace_host.h"
#include "../../port/save/mc_host.h"
#include "../../port/platform/sim_keys.h"
#include "thor_live.h"

#define RING 256 /* ticks of pads kept, a power of two */
#define CHECK 32 /* ticks between two comparisons of the games */
#define VERSION 1
#define APART 3 /* checks one after the other that differ: the state is sent again */
#define AGAIN 5 /* so often at most in one game together */
#define CARD_MAX (16u << 20)
#define TRIES 180     /* to load the state, ten ticks apart: a minute */
#define PATIENCE 1800 /* steps without the other's pad before we give up: half a minute */

enum { M_HELLO = 1, M_STATE, M_READY, M_GO, M_PAD, M_CHECK, M_BYE, M_CARD, M_AGAIN };

typedef struct Pad {
    unsigned int tick; /* the one it is for, + 1; 0: none */
    IcoPadFrame f;
} Pad;

static struct {
    pthread_mutex_t lock;
    pthread_cond_t set; /* what was asked for has begun or been called off */
    ThorLockSend send;
    ThorLockStep step;
    int host, delay, asked, begun;
    int loading, readyHere, readyThere, go, bye;
    unsigned int goTick, sampled, waited, waits, apart, since, tryAt, tries;
    int inRow, again, wantAgain, modes;
    char card[2][600], together[600]; /* the memory cards as they were; the guest's for now */
    size_t cardGot;
    int homeward; /* the guest's way back to the title */
    int press;    /* the host's way to the pause menu: 0, 1 pressing, 2 waiting */
    Pad pads[2][RING];
    uint64_t checks[2][RING / CHECK];
    unsigned int checkTicks[2][RING / CHECK];
    unsigned char *state;
    size_t stateSize, stateGot, stateSent;
    int holding;
    char trouble[160], no[160]; /* no: why it cannot be */
    IcoStateDoneFn chained;
    void *chainedUser;
} s = {.lock = PTHREAD_MUTEX_INITIALIZER, .set = PTHREAD_COND_INITIALIZER};

extern int girlControlMode; /* ico2/common/src/main.c: the game's Players option */

static int hold(void);
static int frame(int port, IcoPadFrame *out);
static void more(void);
static void cardsBack(void);
static void put32(unsigned char *p, uint32_t v);
static uint32_t get32(const unsigned char *p);

/* ----------------------------------------------------------- small things */

static void put32(unsigned char *p, uint32_t v)
{
    p[0] = (unsigned char)v;
    p[1] = (unsigned char)(v >> 8);
    p[2] = (unsigned char)(v >> 16);
    p[3] = (unsigned char)(v >> 24);
}

static uint32_t get32(const unsigned char *p)
{
    return p[0] | (uint32_t)p[1] << 8 | (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24;
}

static void say(int kind)
{
    const unsigned char m[1] = {(unsigned char)kind};

    s.send(m, sizeof m);
}

/* The first setting the two games would compute differently with; the state
   brings the video mode along, and the start stage and the edges' smoothing
   are not the simulation's. */
static int differs(const char *theirs, char *out, size_t size)
{
    static const char *const free_[] = {"video.video_mode", "dev.start_stage",
                                        "video.anti_aliasing"};
    int i;
    size_t k;

    for (i = 0; ICO_SIM_KEYS[i] != NULL; i++) {
        const char *key = ICO_SIM_KEYS[i], *mine = ico_config_get_string(key, "");
        char value[80];

        for (k = 0; k < 3 && strcmp(key, free_[k]) != 0; k++) {}
        if (k < 3) {
            continue;
        }
        (void)ico_sim_keys_value(theirs, key, value, sizeof value);
        if (strcmp(value, mine) != 0 &&
            !(ico_sim_key_is_default(key, strlen(key), value, strlen(value)) &&
              ico_sim_key_is_default(key, strlen(key), mine, strlen(mine)))) {
            snprintf(out, size, "%s = %s", key, value[0] ? value : "default");
            return 1;
        }
    }
    return 0;
}

/* the version, and from the host the settings the game computes with */
static void hello(void)
{
    unsigned char m[4096] = {M_HELLO, VERSION};

    if (s.host) {
        (void)ico_sim_keys_hash((char *)m + 2, sizeof m - 2);
    }
    s.send(m, 2 + strlen((char *)m + 2) + 1);
}

/* the lock held: over, and why */
static void over(const char *why)
{
    if (s.step == THOR_LOCK_OFF) {
        return;
    }
    fprintf(stderr, "thor: together: over at tick %u (%s), waited %u steps, %u checks apart\n",
            ico_host_main_ticks(), why, s.waits, s.apart);
    snprintf(s.trouble, sizeof s.trouble, "%s", why);
    s.step = THOR_LOCK_OFF;
    s.holding = 0;
    thor_host_hold = NULL;
    girlControlMode = 0;
    if (s.host || s.goTick == 0) {
        thor_pad_frame = NULL;
        cardsBack();
    } else { /* the host's world: the guest goes back to the title, then to the own saves */
        s.homeward = 1;
        s.press = 0;
        s.since = ico_host_main_ticks();
    }
    free(s.state);
    s.state = NULL;
}

static int statePath(char *path, size_t size)
{
    return ico_state_slot_path(path, size, ico_state_dir(), ICO_STATE_SLOT_SWITCH, ".ics") == 0;
}

/* --------------------------------------------------------- the memory card

   Both games must find the same card. The guest's is a folder of its own,
   filled with the host's saves: what is saved together lands on the host's
   card and in that folder, never among the guest's own. */

static int savesDir(char *out, size_t size, const char *root)
{
    const int n = snprintf(out, size, "%s/%s", root, ico_region_cur()->mc_save_dir);

    return n > 0 && (size_t)n < size;
}

static int plainName(const char *name)
{
    const size_t n = strlen(name);

    return n > 0 && n < 32 && name[0] != '.' &&
           strspn(name, "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789._-") == n;
}

static void sendCard(void)
{
    static unsigned char m[THOR_LOCK_MESSAGE];
    char dir[600], path[700];
    struct dirent *e;
    DIR *d = savesDir(dir, sizeof dir, s.card[0]) ? opendir(dir) : NULL;

    if (d == NULL) {
        return; /* no saves yet */
    }
    while ((e = readdir(d)) != NULL) {
        struct stat st;
        size_t n, head;
        FILE *f;

        if (!plainName(e->d_name)) {
            continue;
        }
        snprintf(path, sizeof path, "%s/%s", dir, e->d_name);
        if (stat(path, &st) != 0 || !S_ISREG(st.st_mode) || (f = fopen(path, "rb")) == NULL) {
            continue;
        }
        m[0] = M_CARD;
        m[1] = 1; /* the file's first piece */
        put32(m + 2, (uint32_t)st.st_mtime);
        snprintf((char *)m + 6, 32, "%s", e->d_name);
        head = 6 + 32;
        do {
            n = fread(m + head, 1, sizeof m - head, f);
            s.send(m, head + n);
            m[1] = 0;
        } while (n == sizeof m - head);
        fclose(f);
    }
    closedir(d);
}

static void takeCard(const unsigned char *m, size_t size)
{
    char dir[600], path[700], name[32];
    struct timeval times[2] = {{0}};
    FILE *f;

    if (size < 38 || s.host || s.step != THOR_LOCK_SENDING || (s.cardGot += size - 38) > CARD_MAX) {
        return;
    }
    memcpy(name, m + 6, sizeof name);
    name[31] = 0;
    if (!plainName(name) || !savesDir(dir, sizeof dir, s.together)) {
        return;
    }
    (void)mkdir(s.together, 0755);
    (void)mkdir(dir, 0755);
    snprintf(path, sizeof path, "%s/%s", dir, name);
    if ((f = fopen(path, m[1] ? "wb" : "ab")) != NULL) {
        (void)fwrite(m + 38, 1, size - 38, f);
        fclose(f);
        times[0].tv_sec = times[1].tv_sec = get32(m + 2);
        (void)utimes(path, times);
    }
}

static void emptyCard(void)
{
    char dir[600], path[700];
    struct dirent *e;
    DIR *d = savesDir(dir, sizeof dir, s.together) ? opendir(dir) : NULL;

    while (d != NULL && (e = readdir(d)) != NULL) {
        if (plainName(e->d_name)) {
            snprintf(path, sizeof path, "%s/%s", dir, e->d_name);
            (void)remove(path);
        }
    }
    if (d != NULL) {
        closedir(d);
    }
}

static int cardsAside(void)
{
    char pref[500];

    if (s.homeward) { /* still the folder of the last game together */
        s.homeward = 0;
    } else {
        snprintf(s.card[0], sizeof s.card[0], "%s", ico_mc_host_port_root(0));
        snprintf(s.card[1], sizeof s.card[1], "%s", ico_mc_host_port_root(1));
    }
    ico_mc_host_set_port_root(1, "");
    if (s.host) {
        ico_mc_host_set_port_root(0, s.card[0]);
        return 1;
    }
    if (ico_host_pref_dir(pref, sizeof pref) != 0) {
        return 0;
    }
    snprintf(s.together, sizeof s.together, "%s/thor-together", pref);
    emptyCard();
    s.cardGot = 0;
    ico_mc_host_set_port_root(0, s.together);
    return 1;
}

static void cardsBack(void)
{
    ico_mc_host_set_port_root(0, s.card[0]);
    ico_mc_host_set_port_root(1, s.card[1]);
}

/* what both games must agree on: where everybody is */
static uint64_t gameCheck(void)
{
    const uint64_t prime = 1099511628211ull;
    unsigned char bytes[THOR_CHECK_BYTES];
    const size_t n = thor_live_check(bytes, sizeof bytes);
    uint64_t h = 1469598103934665603ull;

    for (size_t i = 0; i < n; i++) {
        h = (h ^ bytes[i]) * prime;
    }
    return h;
}

/* ------------------------------------------------------ the other's words */

static void take(const unsigned char *m, size_t size)
{
    switch (m[0]) {
    case M_HELLO:
        if (size < 3 || m[1] != VERSION || m[size - 1] != 0) {
            snprintf(s.no, sizeof s.no, "The two apps are not of the same version");
        } else if (!s.host) {
            char what[110];

            if (differs((const char *)m + 2, what, sizeof what)) {
                snprintf(s.no, sizeof s.no, "Set this as the other player has it: %s", what);
            }
        }
        break;
    case M_STATE:
        if (size > 9 && !s.host) {
            const uint32_t whole = get32(m + 1), at = get32(m + 5);

            if (whole == 0 || whole > (64u << 20)) {
                break;
            }
            if (!s.state) {
                s.state = malloc(whole);
                s.stateSize = whole;
                s.stateGot = 0;
            }
            if (s.state && s.stateSize == whole && at == s.stateGot && at + (size - 9) <= whole) {
                memcpy(s.state + at, m + 9, size - 9);
                s.stateGot += size - 9;
            }
        }
        break;
    case M_READY: /* what came before it was meant for the game before the state */
        s.readyThere = 1;
        memset(s.pads[1], 0, sizeof s.pads[1]);
        memset(s.checkTicks[1], 0, sizeof s.checkTicks[1]);
        break;
    case M_GO:
        if (size >= 7 && !s.host) {
            s.goTick = get32(m + 1);
            s.delay = m[5];
            s.modes = m[6];
            s.go = 1;
        }
        break;
    case M_PAD:
        if (size >= 11) {
            const uint32_t tick = get32(m + 1);
            Pad *p = &s.pads[s.host ? 1 : 0][tick % RING];

            p->f.buttons = m[5] | (unsigned int)m[6] << 8;
            p->f.lx = m[7];
            p->f.ly = m[8];
            p->f.rx = m[9];
            p->f.ry = m[10];
            p->tick = tick + 1;
        }
        break;
    case M_CHECK:
        if (size >= 13) {
            const uint32_t tick = get32(m + 1), k = tick / CHECK % (RING / CHECK);

            s.checks[1][k] = get32(m + 5) | (uint64_t)get32(m + 9) << 32;
            s.checkTicks[1][k] = tick + 1;
        }
        break;
    case M_BYE:
        s.bye = 1;
        break;
    case M_CARD:
        takeCard(m, size);
        break;
    case M_AGAIN:
        s.wantAgain = 1;
        break;
    default:
        break;
    }
}

void thor_lock_take(const void *message, size_t size)
{
    pthread_mutex_lock(&s.lock);
    while (s.asked &&
           s.step == THOR_LOCK_OFF) { /* the game's thread has not come round to it yet */
        pthread_cond_wait(&s.set, &s.lock);
    }
    if (size >= 1 && size <= THOR_LOCK_MESSAGE && s.step != THOR_LOCK_OFF) {
        take(message, size);
    }
    pthread_mutex_unlock(&s.lock);
}

void thor_lock_begin(int host, int delay, ThorLockSend send)
{
    pthread_mutex_lock(&s.lock);
    if (s.step == THOR_LOCK_OFF) {
        s.host = host;
        s.delay = delay < 1 ? 1 : delay > 20 ? 20 : delay;
        s.send = send;
        s.asked = 1;
        s.bye = s.go = s.readyHere = s.readyThere = 0;
        s.no[0] = 0;
        thor_host_more = more;
    }
    pthread_mutex_unlock(&s.lock);
}

void thor_lock_end(void)
{
    pthread_mutex_lock(&s.lock);
    s.asked = 0;
    s.bye = 1;
    pthread_cond_broadcast(&s.set);
    pthread_mutex_unlock(&s.lock);
}

void thor_lock_status(ThorLockStatus *out)
{
    pthread_mutex_lock(&s.lock);
    memset(out, 0, sizeof *out);
    out->step = s.asked && s.step == THOR_LOCK_OFF ? THOR_LOCK_SENDING : s.step;
    out->host = s.host;
    out->waiting = s.waited > 6;
    out->waits = s.waits;
    out->apart = s.apart;
    memcpy(out->trouble, s.trouble, sizeof out->trouble);
    if (s.stateSize) {
        out->percent = (int)((s.host ? s.stateSent : s.stateGot) * 100 / s.stateSize);
    }
    pthread_mutex_unlock(&s.lock);
}

/* ------------------------------------------- the same state on both sides */

/* refused only for now: between two rooms, during a film, while the card or
   the disc is read */
static int passing(IcoStateResult r)
{
    return r == ICO_STATE_NOT_PAUSED || r == ICO_STATE_STAGE_SWITCH || r == ICO_STATE_CARD_BUSY ||
           r == ICO_STATE_DISC_BUSY || r == ICO_STATE_MOVIE || r == ICO_STATE_PHOTO ||
           r == ICO_STATE_BUSY;
}

static void done(int action, int slot, IcoStateResult result, const char *detail, void *user)
{
    (void)user;
    if (slot != ICO_STATE_SLOT_SWITCH || !s.loading) {
        if (s.chained) {
            s.chained(action, slot, result, detail, s.chainedUser);
        }
        return;
    }
    if (passing(result) && s.tries < TRIES) {
        if (s.tries++ == 0) {
            fprintf(stderr, "thor: together: the state's %s waits: %s\n", action ? "load" : "save",
                    ico_state_result_text(result));
        }
        s.tryAt = ico_host_main_ticks() + 10;
        s.loading = action ? 4 : 0; /* again, and the game goes on until then */
        s.holding = 0;
    } else if (result != ICO_STATE_OK) {
        fprintf(stderr, "thor: together: the state's %s: %d %s\n", action ? "load" : "save",
                (int)result, detail ? detail : "");
        s.loading = -1;
    } else {
        s.loading = action ? 3 : 2; /* loaded, saved */
    }
}

static int readState(void)
{
    char path[600];
    FILE *f = statePath(path, sizeof path) ? fopen(path, "rb") : NULL;
    long size = 0;

    if (!f) {
        return 0;
    }
    if (fseek(f, 0, SEEK_END) == 0 && (size = ftell(f)) > 0 && fseek(f, 0, SEEK_SET) == 0) {
        s.state = malloc((size_t)size);
        s.stateSize = (size_t)size;
        s.stateSent = 0;
        if (s.state && fread(s.state, 1, s.stateSize, f) != s.stateSize) {
            free(s.state);
            s.state = NULL;
        }
    }
    fclose(f);
    return s.state != NULL;
}

static int writeState(void)
{
    char path[600];
    FILE *f = statePath(path, sizeof path) ? fopen(path, "wb") : NULL;
    int ok;

    if (!f) {
        return 0;
    }
    ok = fwrite(s.state, 1, s.stateSize, f) == s.stateSize;
    return fclose(f) == 0 && ok;
}

/* the state in the file loaded: by the host too, so that both come from the
   same place */
static void loadState(void)
{
    s.loading = 1;
    ico_state_request_load(ICO_STATE_SLOT_SWITCH);
}

static void sendState(void)
{
    unsigned char m[THOR_LOCK_MESSAGE];
    int n;

    for (n = 0; n < 4 && s.stateSent < s.stateSize; n++) { /* about 8 MB a second */
        size_t part = s.stateSize - s.stateSent;

        part = part > sizeof m - 9 ? sizeof m - 9 : part;
        m[0] = M_STATE;
        put32(m + 1, (uint32_t)s.stateSize);
        put32(m + 5, (uint32_t)s.stateSent);
        memcpy(m + 9, s.state + s.stateSent, part);
        s.send(m, part + 9);
        s.stateSent += part;
    }
}

static void saving(unsigned int tick)
{
    if (s.loading == 2) {
        s.loading = 0;
        if (!readState()) {
            over("The game's state could not be read");
            return;
        }
        s.step = THOR_LOCK_SENDING;
        loadState();
        return;
    }
    if (s.loading == 1) {
        return;
    }
    if (ico_state_can_save_here()) {
        girlControlMode = 1;
        s.loading = 1;
        s.holding = 1; /* the game stands still from the state on */
        ico_state_request_save(ICO_STATE_SLOT_SWITCH);
    } else if (s.press == 0) {
        s.press = 1;
        s.since = tick;
    } else if (tick - s.since > 400) {
        over("The game does not pause here");
    }
}

static void sending(void)
{
    if (s.host && s.stateSent < s.stateSize) {
        sendState();
    }
    if (!s.host && s.loading == 0 && s.stateSize && s.stateGot == s.stateSize) {
        if (!writeState()) {
            over("The game's state could not be kept");
            return;
        }
        loadState();
    }
    if (s.loading == 4 && (int)(ico_host_main_ticks() - s.tryAt) >= 0) {
        s.holding = 1;
        loadState();
    }
    if (s.loading == 3 && !s.readyHere && (!s.host || s.stateSent == s.stateSize)) {
        s.readyHere = 1;
        free(s.state);
        s.state = NULL;
        if (!s.host) {
            say(M_READY);
        }
    }
    if (s.host && s.readyHere && s.readyThere) {
        unsigned char m[7] = {M_GO};

        s.goTick = ico_host_main_ticks();
        put32(m + 1, s.goTick);
        m[5] = (unsigned char)s.delay;
        s.modes = thor_pad_modes(-1);
        m[6] = (unsigned char)s.modes;
        s.send(m, sizeof m);
        s.go = 1;
    }
    if (s.go && s.readyHere) {
        if (s.goTick != ico_host_main_ticks()) {
            over("The two games do not begin at the same moment");
            return;
        }
        (void)thor_pad_modes(s.modes);
        s.sampled = s.goTick - 1;
        s.waited = 0;
        s.step = THOR_LOCK_PLAYING;
        fprintf(stderr, "thor: together: playing from tick %u as the %s, pads %d ticks ahead\n",
                s.goTick, s.host ? "host" : "guest", s.delay);
    }
}

/* ------------------------------------------------------------ in the loop */

/* the games have drifted apart: the host's state once more */
static void startOver(unsigned int tick)
{
    if (s.host) {
        say(M_AGAIN);
    }
    s.wantAgain = s.inRow = 0;
    s.loading = s.go = s.readyHere = s.readyThere = 0;
    s.stateSize = s.stateGot = s.stateSent = 0;
    s.press = 0;
    s.tries = 0;
    s.since = tick;
    s.step = s.host ? THOR_LOCK_SAVING : THOR_LOCK_SENDING;
    s.holding = !s.host;
    memset(s.pads, 0, sizeof s.pads);
    memset(s.checkTicks, 0, sizeof s.checkTicks);
}

/* the guest after a game together: out of a pause, to the title, and there
   the own memory card again */
static void goHome(unsigned int tick)
{
    const int at = thor_live_title();

    s.press = at < 0; /* paused */
    if (at > 0) {
        s.homeward = 0;
        thor_pad_frame = NULL;
        cardsBack();
        fprintf(stderr, "thor: together: back at the title, tick %u\n", tick);
    }
}

/* host_loop.c, after a step or in its place while the game waits */
static void more(void)
{
    const unsigned int tick = ico_host_main_ticks();

    pthread_mutex_lock(&s.lock);
    if (s.asked && s.step == THOR_LOCK_OFF) {
        s.asked = 0;
        s.trouble[0] = 0;
        s.loading = s.press = 0;
        s.waits = s.apart = s.waited = s.tries = 0;
        s.stateSize = s.stateGot = s.stateSent = 0;
        memset(s.pads, 0, sizeof s.pads);
        memset(s.checkTicks, 0, sizeof s.checkTicks);
        s.step = s.host ? THOR_LOCK_SAVING : THOR_LOCK_SENDING;
        s.holding = !s.host;
        if (!s.begun) {
            s.begun = 1;
            s.chained = ico_state_get_done_callback(&s.chainedUser);
            ico_state_set_done_callback(done, NULL);
        }
        s.goTick = 0;
        s.inRow = s.again = s.wantAgain = 0;
        thor_host_hold = hold;
        thor_pad_frame = frame;
        if (!cardsAside()) {
            snprintf(s.no, sizeof s.no, "There is no folder for the saves");
        }
        hello();
        if (s.host) {
            sendCard();
        }
        pthread_cond_broadcast(&s.set);
    }
    if (s.step != THOR_LOCK_OFF && s.bye) {
        say(M_BYE);
        over("The other player is gone");
    } else if (s.step != THOR_LOCK_OFF && s.no[0]) {
        say(M_BYE);
        over(s.no);
    } else if (s.step != THOR_LOCK_OFF && s.loading < 0) {
        say(M_BYE);
        over("The two games could not be brought together");
    } else if (s.step == THOR_LOCK_PLAYING && s.wantAgain) {
        fprintf(stderr, "thor: together: the state is sent again, tick %u\n", tick);
        startOver(tick);
    } else if (s.step == THOR_LOCK_OFF && s.homeward) {
        goHome(tick);
    } else if (s.step == THOR_LOCK_SAVING) {
        saving(tick);
    } else if (s.step == THOR_LOCK_SENDING) {
        sending();
    }
    pthread_mutex_unlock(&s.lock);
}

/* the pad of this device for the tick that lies ahead, once a tick */
static void sample(unsigned int tick)
{
    unsigned char m[11] = {M_PAD};
    const unsigned int at = tick + (unsigned int)s.delay;
    Pad *p = &s.pads[s.host ? 0 : 1][at % RING];

    thor_pad_frame = NULL; /* the live pad */
    ico_input_frame_for_port(0, &p->f);
    thor_pad_frame = frame;
    if (s.host && tick - s.goTick < 14) { /* out of the pause menu the state was saved in */
        p->f.buttons = tick - s.goTick >= 10 ? ICO_PAD_START : 0u;
    }
    p->tick = at + 1;
    put32(m + 1, at);
    m[5] = (unsigned char)p->f.buttons;
    m[6] = (unsigned char)(p->f.buttons >> 8);
    m[7] = p->f.lx;
    m[8] = p->f.ly;
    m[9] = p->f.rx;
    m[10] = p->f.ry;
    s.send(m, sizeof m);
}

static void check(unsigned int tick)
{
    const unsigned int k = tick / CHECK % (RING / CHECK);
    int i;

    if (tick % CHECK == 0) {
        unsigned char m[13] = {M_CHECK};
        const uint64_t h = gameCheck();

        s.checks[0][k] = h;
        s.checkTicks[0][k] = tick + 1;
        put32(m + 1, tick);
        put32(m + 5, (uint32_t)h);
        put32(m + 9, (uint32_t)(h >> 32));
        s.send(m, sizeof m);
    }
    for (i = 0; i < RING / CHECK; i++) {
        if (s.checkTicks[0][i] && s.checkTicks[0][i] == s.checkTicks[1][i]) {
            if (s.checks[0][i] == s.checks[1][i]) {
                s.inRow = 0;
            } else {
                fprintf(stderr, "thor: together: the games differ at tick %u\n",
                        s.checkTicks[0][i] - 1);
                s.apart++;
                if (++s.inRow >= APART && s.host && !s.wantAgain) {
                    if (++s.again > AGAIN) {
                        snprintf(s.no, sizeof s.no, "The two games drift apart");
                    }
                    s.wantAgain = 1;
                }
            }
            s.checkTicks[0][i] = s.checkTicks[1][i] = 0;
        }
    }
}

/* host_loop.c, before a step: 1 to let the game wait */
static int hold(void)
{
    const unsigned int tick = ico_host_main_ticks();
    int wait = 0;

    pthread_mutex_lock(&s.lock);
    if (s.step != THOR_LOCK_PLAYING) {
        wait = s.holding;
    } else {
        if (tick != s.sampled) {
            s.sampled = tick;
            sample(tick);
            check(tick);
        }
        if (tick >= s.goTick + (unsigned int)s.delay &&
            s.pads[s.host ? 1 : 0][tick % RING].tick != tick + 1) {
            wait = 1;
            s.waits++;
            if (++s.waited > PATIENCE) {
                s.bye = 1;
            }
        } else {
            s.waited = 0;
        }
    }
    pthread_mutex_unlock(&s.lock);
    return wait;
}

/* pad_host.c: the pad both games read at this tick; 0: the live one */
static int frame(int port, IcoPadFrame *out)
{
    const unsigned int tick = ico_host_main_ticks();
    int mine = 0;

    pthread_mutex_lock(&s.lock);
    if (s.step == THOR_LOCK_PLAYING && (unsigned int)port < 2) {
        const Pad *p = &s.pads[port][tick % RING];

        mine = 1;
        if (out == NULL) {
            /* only asked */
        } else if (p->tick == tick + 1) {
            *out = p->f;
        } else {
            memset(out, 0, sizeof *out);
            out->lx = out->ly = out->rx = out->ry = ICO_PAD_STICK_CENTRE;
            if (tick >= s.goTick + (unsigned int)s.delay) {
                fprintf(stderr, "thor: together: no pad of player %d for tick %u\n", port + 1,
                        tick);
            }
        }
    } else if (((s.step == THOR_LOCK_SAVING && s.press) ||
                (s.homeward && s.step == THOR_LOCK_OFF)) &&
               port == 0) {
        mine = 1;
        if (out != NULL) {
            memset(out, 0, sizeof *out);
            out->lx = out->ly = out->rx = out->ry = ICO_PAD_STICK_CENTRE;
            out->buttons = s.press && (tick - s.since) % 60 < 4 ? ICO_PAD_START : 0u;
        }
    }
    if (!mine && s.step == THOR_LOCK_SAVING && s.again && port == 1) { /* it stays plugged in */
        mine = 1;
        if (out != NULL) {
            memset(out, 0, sizeof *out);
            out->lx = out->ly = out->rx = out->ry = ICO_PAD_STICK_CENTRE;
        }
    }
    pthread_mutex_unlock(&s.lock);
    return mine;
}
