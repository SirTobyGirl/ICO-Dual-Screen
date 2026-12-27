/*
 * thor/native/thor_android.c: between the game and the lower screen's Java
 * (io.github.sirtobygirl.ico.ThorNative). The game's thread fills a copy once a
 * tick (thor_host_poll); Java's threads take from it under a lock held only
 * while copying. What the lower screen asks for waits in a queue until the
 * game's thread takes it, and goes through upstream's own ways in.
 */
#include <jni.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../../port/game/options.h"
#include "../../port/game/state_rules.h"
#include "../../port/game/video_options.h"
#include "../../port/include/ico_gamestate.h"
#include "../../port/input/input.h"
#include "../../port/input/pad_light.h"
#include "../../port/platform/fpenv.h"
#include "../../port/platform/state.h"
#include "../../port/platform/trace_host.h"
#include "../render/thor_ghosts.h"
#include "../render/thor_lower.h"
#include "thor.h"
#include "thor_buttons.h"
#include "thor_live.h"
#include "thor_lock.h"

/* not from android/native_window_jni.h: see thor_lower.c */
typedef struct ANativeWindow ANativeWindow;
extern ANativeWindow *ANativeWindow_fromSurface(JNIEnv *env, jobject surface);
extern void ANativeWindow_release(ANativeWindow *window);

#define ROOMS 128
#define ASKS 32

enum { ASK_STATE_SAVE = 1, ASK_STATE_LOAD };

static pthread_mutex_t s_lock = PTHREAD_MUTEX_INITIALIZER;
static float s_now[THOR_VALUES];
static ThorMark s_marks[THOR_MARKS];
static int s_markCount;
static char s_room[64];
static ThorPlan s_plan; /* what Java takes */
static unsigned int s_planNumber;

static struct {
    int what, a, b;
} s_asks[ASKS];

static int s_askCount;
static atomic_uint s_buttons;
static atomic_int s_caps;
static atomic_int s_mode = -1; /* what the lower screen asked for */
static _Atomic float s_reach = 1.0f; /* thor_view_reach, from the lower screen's place */
static atomic_uint s_press;          /* what we press ourselves, to pause for a save state */
static char s_states[2048];

/* --- Mode: all of upstream's picture settings behind one choice ------------- */

enum { MODE_QUALITY, MODE_PERFORMANCE }; /* ThorFamily.MODES */

/* What each sets is in docs/THOR_PORT.md, "Modes". Also puts right what an
   earlier build's panel, or a settings file, had changed. */
static void use_mode(int mode)
{
    IcoVideoOptions was, o;

    ico_video_get(&was);
    o = was;
    ico_video_set_preset(&o, ICO_VIDEO_ENHANCED); /* the screen's own size and shape */
    o.framerate = 60;
    /* Not the lock to the display: once a present has waited for it, upstream's
       rule leaves out the pictures between the steps, the GPU's clock stays at
       its lowest, every probe is late again, and the game stays at 30. Mailbox
       does not tear either, and holds 60 (docs/THOR_PORT.md, "Modes"). */
    o.vsync = 0;
    o.antiAlias = mode == MODE_QUALITY ? ICO_AA_MSAA4 : ICO_AA_OFF;
    o.downsample = ICO_DOWNSAMPLE_OFF;
    o.upscale = ICO_UPSCALE_OFF;
    o.crt = 0;
    o.toneGamma = o.toneBrightness = o.toneContrast = o.toneSaturation = ICO_TONE_DEFAULT;
    o.effectGlow = o.effectDepthOfField = o.effectSoftening = o.effectMotionBlur = 1;
    o.effectFog = o.effectCinematicBars = 1;
    o.showFps = 0;
    o.dumpTextures = o.dumpModels = 0;
    thor_fog_distance = mode == MODE_QUALITY ? 1.5f : 1.0f;
    if (memcmp(&was, &o, sizeof o) != 0) {
        ico_video_set(&o);
        if (ico_video_save() != 0) {
            fprintf(stderr, "thor: the settings could not be written\n");
        }
    }
    ico_opt_set_stick_fix(1); /* he runs wherever the stick points */
    ico_opt_set_door_fix(1);  /* no door sends the two straight back */
}

void thor_mode_first(void)
{
    IcoVideoOptions o;

    ico_video_get(&o);
    if (ico_video_preset(&o) == ICO_VIDEO_ORIGINAL) { /* as upstream starts */
        use_mode(MODE_PERFORMANCE);                   /* ThorConfig.MODE */
    }
}

static void mode_step(void)
{
    static int s_used = -1;
    const int mode = atomic_load(&s_mode);

    if (mode >= 0 && mode != s_used) {
        s_used = mode;
        use_mode(mode);
        fprintf(stderr, "thor: mode %s\n", mode == MODE_QUALITY ? "quality" : "performance");
    }
}

/* --- save states: upstream's four slots ------------------------------------ */

static void write_states(void)
{
    IcoStateSlotInfo slots[ICO_STATE_SLOTS];
    char text[sizeof s_states];
    size_t at = 0;
    int i;

    text[0] = '\0';
    if (ico_state_available()) {
        ico_state_list(slots);
        for (i = 0; i < ICO_STATE_SLOTS && at < sizeof text; i++) {
            const IcoStateSlotInfo *s = &slots[i];

            at += (size_t)snprintf(text + at, sizeof text - at, "%d\t%s\t%u\t%lld\t%s\n",
                                   !s->present   ? 0
                                   : s->loadable ? 2
                                                 : 1,
                                   s->present ? thor_live_stage(s->stage_no) : "",
                                   s->play_frames / 60u, /* as ico_gs_play_seconds */
                                   s->saved_at, s->present ? s->png_path : "");
        }
    }
    pthread_mutex_lock(&s_lock);
    memcpy(s_states, text, sizeof text);
    pthread_mutex_unlock(&s_lock);
}

/* A save needs the pause menu up. From play we press Start, save, and press
   Start again; where the game does not pause we let it be. */
static struct {
    int slot;   /* 0: nothing to do */
    int step;   /* 0 press, 1 wait for the menu, 2 saved: close it */
    int opened; /* the menu is there because of us */
    unsigned int since;
} s_save;

#define PRESS_TICKS 4
#define PAUSE_WAIT 120

static void save_steps(unsigned int tick)
{
    const unsigned int gone = tick - s_save.since;

    if (s_save.slot == 0) {
        return;
    }
    if (s_save.step == 0) {
        if (ico_state_can_save_here()) {
            ico_state_request_save(s_save.slot);
            s_save.step = 2;
            s_save.since = tick;
        } else {
            atomic_store(&s_press, ICO_PAD_START);
            s_save.opened = 1;
            s_save.step = 1;
            s_save.since = tick;
        }
    } else if (s_save.step == 1) {
        if (gone >= PRESS_TICKS) {
            atomic_store(&s_press, 0u);
        }
        if (gone > PRESS_TICKS && ico_state_can_save_here()) {
            ico_state_request_save(s_save.slot);
            s_save.step = 2;
            s_save.since = tick;
        } else if (gone > PAUSE_WAIT) {
            s_save.slot = 0;
        }
    } else if (!s_save.opened || gone >= 20 + PRESS_TICKS) {
        atomic_store(&s_press, 0u);
        s_save.slot = 0;
    } else if (gone >= 20) {
        atomic_store(&s_press, ICO_PAD_START);
    }
}

/* --- the game's thread ------------------------------------------------------ */

static void carry_out(void)
{
    int what[ASKS], a[ASKS], b[ASKS], n, i;
    ThorLockStatus together;

    pthread_mutex_lock(&s_lock);
    n = s_askCount;
    s_askCount = 0;
    for (i = 0; i < n; i++) {
        what[i] = s_asks[i].what;
        a[i] = s_asks[i].a;
        b[i] = s_asks[i].b;
    }
    pthread_mutex_unlock(&s_lock);
    thor_lock_status(&together);
    if (together.step != THOR_LOCK_OFF) {
        return; /* a change on one device only would part the two games */
    }
    mode_step();
    for (i = 0; i < n; i++) {
        switch (what[i]) {
        case ASK_STATE_SAVE:
            if (s_save.slot == 0 && a[i] >= 1 && a[i] <= ICO_STATE_SLOTS) {
                s_save.slot = a[i];
                s_save.step = s_save.opened = 0;
            }
            break;
        case ASK_STATE_LOAD:
            ico_state_request_load(a[i]);
            break;
        default:
            break;
        }
    }
}

/* the plan is drawn up when the room or something solid in it has moved, at
   most twice a second */
static void plan(unsigned int tick, unsigned int *number)
{
    static ThorPlan s_next;
    static unsigned int s_key, s_tick;
    unsigned int key;

    if (tick - s_tick < 30) {
        return;
    }
    s_tick = tick;
    key = thor_live_plan_key();
    if (key == 0 || key == s_key || !thor_live_plan(&s_next)) {
        return;
    }
    s_key = key;
    pthread_mutex_lock(&s_lock);
    {
        const ThorPlan old = s_plan;

        s_plan = s_next;
        s_next = old;
        *number = ++s_planNumber;
    }
    pthread_mutex_unlock(&s_lock);
}

/* the button prompts in the handheld's colours. Its pad reports itself with
   A, B, X and Y, so where nothing is chosen the Xbox set is meant. */
static void button_caps(void)
{
    static int s_kind = -1;
    const int kind = atomic_load(&s_caps);

    if (kind == s_kind) {
        return;
    }
    s_kind = kind;
    thor_buttons_use(kind);
    if (kind != THOR_BUTTONS_UPSTREAM && ico_opt_button_pictures() == ICO_BUTTON_PICTURES_AUTO) {
        ico_opt_set_button_pictures(ICO_BUTTON_PICTURES_XBOX);
    }
}

void thor_host_poll(void)
{
    static unsigned int s_tick = ~0u, s_number;
    const unsigned int tick = ico_host_main_ticks();
    float now[THOR_VALUES];
    ThorMark marks[THOR_MARKS];
    IcoPadLightRgb light;
    int count;

    ico_fpenv_host_enter();
    carry_out();
    thor_view_reach = atomic_load(&s_reach);
    button_caps();
    if (tick != s_tick) {
        s_tick = tick;
        thor_live_read(now);
        count = thor_live_marks(marks);
        plan(tick, &s_number);
        save_steps(tick);
        if (tick % 30 == 0) {
            write_states();
        }
        now[THOR_FLOOR] = (float)s_number;
        now[THOR_LIGHT] =
            ico_pad_light_now(&light) ? (float)((light.r << 16) | (light.g << 8) | light.b) : -1.0f;
        now[THOR_CAN_SAVE_STATE] = (float)(ico_state_available() && ico_state_can_save_here());
        pthread_mutex_lock(&s_lock);
        memcpy(s_now, now, sizeof now);
        memcpy(s_marks, marks, (size_t)count * sizeof marks[0]);
        s_markCount = count;
        snprintf(s_room, sizeof s_room, "%s", thor_live_room());
        pthread_mutex_unlock(&s_lock);
    }
    ico_fpenv_sim_enter();
}

void thor_pad_merge(IcoVirtualPad *v)
{
    const unsigned int held = atomic_load_explicit(&s_buttons, memory_order_relaxed) |
                              atomic_load_explicit(&s_press, memory_order_relaxed);

    v->buttons |= held;
    v->menu_buttons |= held;
}

/* --- Java's threads ------------------------------------------------------------ */

#define THOR_JNI(type, name) JNIEXPORT type JNICALL Java_io_github_sirtobygirl_ico_ThorNative_##name

static jfloatArray floats(JNIEnv *env, const float *data, size_t n)
{
    jfloatArray out = (*env)->NewFloatArray(env, (jsize)n);

    if (out != NULL && n != 0) {
        (*env)->SetFloatArrayRegion(env, out, 0, (jsize)n, data);
    }
    return out;
}

THOR_JNI(void, state)(JNIEnv *env, jclass cls, jfloatArray into)
{
    float now[THOR_VALUES];

    (void)cls;
    pthread_mutex_lock(&s_lock);
    memcpy(now, s_now, sizeof now);
    pthread_mutex_unlock(&s_lock);
    if ((*env)->GetArrayLength(env, into) >= THOR_VALUES) {
        (*env)->SetFloatArrayRegion(env, into, 0, THOR_VALUES, now);
    }
}

THOR_JNI(jfloatArray, marks)(JNIEnv *env, jclass cls)
{
    ThorMark marks[THOR_MARKS];
    int n;

    (void)cls;
    pthread_mutex_lock(&s_lock);
    n = s_markCount;
    memcpy(marks, s_marks, (size_t)n * sizeof marks[0]);
    pthread_mutex_unlock(&s_lock);
    return floats(env, &marks[0].kind, (size_t)n * 5);
}

THOR_JNI(jstring, room)(JNIEnv *env, jclass cls)
{
    char room[sizeof s_room];

    (void)cls;
    pthread_mutex_lock(&s_lock);
    memcpy(room, s_room, sizeof room);
    pthread_mutex_unlock(&s_lock);
    return (*env)->NewStringUTF(env, room);
}

THOR_JNI(jfloatArray, plan)(JNIEnv *env, jclass cls)
{
    float *copy = NULL;
    size_t n;
    jfloatArray out;

    (void)cls;
    pthread_mutex_lock(&s_lock);
    n = s_plan.used;
    if (n != 0 && (copy = malloc(n * sizeof(float))) != NULL) {
        memcpy(copy, s_plan.data, n * sizeof(float));
    }
    pthread_mutex_unlock(&s_lock);
    if (copy == NULL) {
        return NULL;
    }
    out = floats(env, copy, n);
    free(copy);
    return out;
}

/* a room's place in the castle: turn, x, y, z; null when the game has none.
   Reads a table that never changes. */
THOR_JNI(jfloatArray, place)(JNIEnv *env, jclass cls, jint stage)
{
    float at[4];

    (void)cls;
    return thor_live_place(stage, at) ? floats(env, at, 4) : NULL;
}

THOR_JNI(jstring, kinds)(JNIEnv *env, jclass cls)
{
    char text[4096];

    (void)cls;
    thor_live_kinds(text, sizeof text);
    return (*env)->NewStringUTF(env, text);
}

/* a line a slot: 0 empty, 1 not for this build, 2 good; the room; play time in
   seconds; when, in seconds since 1970; the picture's path */
THOR_JNI(jstring, states)(JNIEnv *env, jclass cls)
{
    char text[sizeof s_states];

    (void)cls;
    pthread_mutex_lock(&s_lock);
    memcpy(text, s_states, sizeof text);
    pthread_mutex_unlock(&s_lock);
    return (*env)->NewStringUTF(env, text);
}

THOR_JNI(void, ask)(JNIEnv *env, jclass cls, jint what, jint a, jint b)
{
    (void)env;
    (void)cls;
    pthread_mutex_lock(&s_lock);
    if (s_askCount < ASKS) {
        s_asks[s_askCount].what = what;
        s_asks[s_askCount].a = a;
        s_asks[s_askCount].b = b;
        s_askCount++;
    }
    pthread_mutex_unlock(&s_lock);
}

THOR_JNI(void, buttons)(JNIEnv *env, jclass cls, jint held)
{
    (void)env;
    (void)cls;
    atomic_store_explicit(&s_buttons, (unsigned int)held, memory_order_relaxed);
}

/* twelve floats each: ThorGhost, and one unused */
THOR_JNI(void, ghosts)(JNIEnv *env, jclass cls, jfloatArray figures, jint count)
{
    float f[THOR_GHOSTS][12];
    ThorGhost ghosts[THOR_GHOSTS];
    int i;

    (void)cls;
    count = count < 0 ? 0 : count > THOR_GHOSTS ? THOR_GHOSTS : count;
    if ((*env)->GetArrayLength(env, figures) < count * 12) {
        return;
    }
    (*env)->GetFloatArrayRegion(env, figures, 0, count * 12, &f[0][0]);
    for (i = 0; i < count; i++) {
        memcpy(&ghosts[i], f[i], sizeof ghosts[i]);
    }
    thor_ghosts_set(ghosts, count);
}

THOR_JNI(void, mode)(JNIEnv *env, jclass cls, jint mode)
{
    (void)env;
    (void)cls;
    atomic_store(&s_mode, mode);
}

THOR_JNI(void, buttonCaps)(JNIEnv *env, jclass cls, jint kind)
{
    (void)env;
    (void)cls;
    atomic_store(&s_caps, kind);
}

THOR_JNI(void, lowerSurface)(JNIEnv *env, jclass cls, jobject surface)
{
    ANativeWindow *window = surface ? ANativeWindow_fromSurface(env, surface) : NULL;

    (void)cls;
    thor_lower_window(window);
    if (window) {
        ANativeWindow_release(window); /* thor_lower_window holds its own */
    }
}

THOR_JNI(void, lowerArea)(JNIEnv *env, jclass cls, jfloat down, jfloat wide, jfloat high,
                          jfloat side)
{
    const ThorViewArea area = {down, wide, high, side};

    (void)env;
    (void)cls;
    thor_view_set(high > 0.0f ? &area : NULL);
    atomic_store(&s_reach, high > 0.0f ? 2.0f * (down + high) - 1.0f : 1.0f);
}
