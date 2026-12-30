/* thor/render/thor_ghosts.c: see thor_ghosts.h. */
#include "thor_ghosts.h"

#include <math.h>
#include <pthread.h>
#include <stdint.h>
#include <string.h>

#include "../../port/render/rd.h"

extern char *matrixptr;         /* ico2/seki/src/Matrix.c: the frame's matrices */
extern void (*thor_draw)(void); /* ico2/seki/src/DisplayList.c */

#define TICK (1.0f / 30.0f)
#define LIST 6  /* the lightning's: light over the finished room, before the glow */
#define DOTS 48 /* of one figure */
#define SOFT 32 /* the light's picture, texels across */

static pthread_mutex_t s_lock = PTHREAD_MUTEX_INITIALIZER;
static ThorGhost s_ghosts[THOR_GHOSTS];
static int s_count;

/* one figure's walk, kept from tick to tick */
static struct {
    float id, phase, stride, bright;
} s_walks[THOR_GHOSTS];

typedef struct Dots {
    float at[DOTS][5]; /* x right, y up, z ahead of the root; radius; brightness */
    int n;
} Dots;

void thor_ghosts_set(const ThorGhost *ghosts, int n)
{
    pthread_mutex_lock(&s_lock);
    s_count = n < 0 ? 0 : n > THOR_GHOSTS ? THOR_GHOSTS : n;
    memcpy(s_ghosts, ghosts, (size_t)s_count * sizeof *ghosts);
    if (s_count != 0) {
        thor_draw = thor_ghosts_draw;
    }
    pthread_mutex_unlock(&s_lock);
}

static RdTex soft(void)
{
    static RdTex tex;
    static uint8_t px[SOFT * SOFT][4];
    int x, y;

    if (tex.id == 0) {
        for (y = 0; y < SOFT; y++) {
            for (x = 0; x < SOFT; x++) {
                const float dx = ((float)x + 0.5f) / (SOFT / 2) - 1.0f;
                const float dy = ((float)y + 0.5f) / (SOFT / 2) - 1.0f;
                const float d = 1.0f - sqrtf(dx * dx + dy * dy);

                memset(px[y * SOFT + x], 0x80, 3);
                px[y * SOFT + x][3] = d > 0.0f ? (uint8_t)(d * d * (3.0f - 2.0f * d) * 128.0f) : 0;
            }
        }
        tex = rd_create_texture(SOFT, SOFT, px, RD_TEXA_80_80, "thor ghost");
    }
    return tex;
}

static void dot(Dots *d, float x, float y, float z, float r, float bright)
{
    if (d->n < DOTS) {
        float *at = d->at[d->n++];

        at[0] = x;
        at[1] = y;
        at[2] = z;
        at[3] = r;
        at[4] = bright;
    }
}

/* a limb from a joint: two bones, each a few dots; angles forward from hanging down */
static void limb(Dots *d, float x, float y, float upper, float lower, float a, float b, float r)
{
    float z = 0.0f;
    int i;

    for (i = 1; i <= 3; i++) {
        dot(d, x, y - cosf(a) * upper * (float)i / 3, z + sinf(a) * upper * (float)i / 3, r, 0.55f);
    }
    y -= cosf(a) * upper;
    z += sinf(a) * upper;
    for (i = 1; i <= 3; i++) {
        dot(d, x, y - cosf(b) * lower * (float)i / 3, z + sinf(b) * lower * (float)i / 3,
            r * (1.0f - 0.1f * (float)i), 0.55f);
    }
}

/* tall: his height over the root to hers; the root is at the hips */
static void figure(Dots *d, float phase, float stride, float tall, int horns)
{
    const float swing = sinf(phase) * 0.7f * stride, bob = fabsf(cosf(phase)) * 3.0f * stride;
    const float lean = 6.0f * stride;
    int side;

    d->n = 0;
    dot(d, 0, 58 * tall + bob, lean, 15, 0.9f); /* head */
    if (horns) {
        for (side = -1; side <= 1; side += 2) {
            dot(d, (float)side * 13, 64 + bob, lean, 6, 0.8f);
            dot(d, (float)side * 18, 71 + bob, lean, 5, 0.8f);
        }
    }
    dot(d, 0, 40 * tall + bob, lean * 0.7f, 15, 0.7f);
    dot(d, -8, 36 * tall + bob, lean * 0.6f, 12, 0.5f);
    dot(d, 8, 36 * tall + bob, lean * 0.6f, 12, 0.5f);
    dot(d, 0, 26 * tall + bob, lean * 0.4f, 15, 0.7f);
    dot(d, 0, 13 * tall + bob, lean * 0.2f, 14, 0.7f);
    dot(d, 0, 2, 0, 14, 0.6f);
    for (side = -1; side <= 1; side += 2) {
        const float leg = swing * (float)side, back = leg < 0.0f ? leg * 1.4f : leg * 0.3f;

        limb(d, (float)side * 14, 40 * tall + bob, 20 * tall, 19 * tall, -leg * 0.9f,
             -leg * 0.9f + 0.5f * stride, 7);
        limb(d, (float)side * 7, 0, 24 * tall, 26 * tall, leg, leg + back - 0.15f * stride, 9);
    }
    dot(d, 0, 20, 0, 62, 0.14f); /* the air round it */
}

static void apply(float out[4], const float *m, const float *v)
{
    int k;

    for (k = 0; k < 4; k++) {
        out[k] = m[k] * v[0] + m[4 + k] * v[1] + m[8 + k] * v[2] + m[12 + k];
    }
}

/* a dot as two triangles facing the camera; how many vertices */
static int quad(RdScreenVtx *v, const float view[4], float r, const uint8_t rgba[4])
{
    static const signed char corner[6][2] = {{-1, -1}, {1, -1}, {-1, 1}, {1, -1}, {1, 1}, {-1, 1}};
    const float *proj = (const float *)(matrixptr + 0xC0);
    int i;

    for (i = 0; i < 6; i++) {
        const float at[3] = {view[0] + (float)corner[i][0] * r, view[1] + (float)corner[i][1] * r,
                             view[2]};
        float p[4], q;

        apply(p, proj, at);
        if (p[3] < 10.0f) {
            return 0; /* behind the camera, or in it */
        }
        q = 1.0f / p[3];
        p[0] *= q * 16.0f;
        p[1] *= q * 16.0f;
        p[2] *= q * 16.0f;
        if (p[0] < 0.0f || p[0] > 65535.0f || p[1] < 0.0f || p[1] > 65535.0f || p[2] < 0.0f) {
            return 0;
        }
        v[i].x = (int32_t)p[0];
        v[i].y = (int32_t)p[1];
        v[i].z = (uint32_t)p[2];
        v[i].s = (corner[i][0] > 0 ? 1.0f : 0.0f) * q;
        v[i].t = (corner[i][1] > 0 ? 1.0f : 0.0f) * q;
        v[i].q = q;
        memcpy(v[i].rgba, rgba, 4);
    }
    return 6;
}

static void body(const Dots *d, const float at[3], float turn, const float colour[3], float bright,
                 RdKey key)
{
    const float *view = (const float *)(matrixptr + 0x80);
    const float s = sinf(turn), c = cosf(turn);
    int i;

    for (i = 0; i < d->n; i++) {
        const float *p = d->at[i];
        /* the game's y grows downwards */
        const float w[3] = {at[0] + p[0] * c + p[2] * s, at[1] - p[1], at[2] - p[0] * s + p[2] * c};
        const uint8_t rgba[4] = {(uint8_t)colour[0], (uint8_t)colour[1], (uint8_t)colour[2],
                                 (uint8_t)(p[4] * bright * 96.0f)};
        RdScreenVtx v[6];
        float e[4];

        apply(e, view, w);
        if (quad(v, e, p[3] * 1.25f, rgba) == 6) {
            rd_screen_prims(RD_PRIM_TRIANGLES, v, 6, RD_SPACE_WORLD, 0, key ? key + (RdKey)i : 0);
        }
    }
}

void thor_ghosts_draw(void)
{
    static const float ice[3] = {150, 188, 212}, pale[3] = {214, 212, 196};
    static const RdTestState depth = {.zte = 1, .ztst = RD_ZTST_GEQUAL};
    static int marks[THOR_GHOSTS][2]; /* their addresses are the draws' keys */
    ThorGhost ghosts[THOR_GHOSTS];
    int n, i, before;
    Dots dots;

    pthread_mutex_lock(&s_lock);
    n = s_count;
    memcpy(ghosts, s_ghosts, (size_t)n * sizeof *ghosts);
    pthread_mutex_unlock(&s_lock);
    if (n == 0) {
        thor_draw = NULL;
        return;
    }
    before = rd_current_list();
    rd_select_list(LIST);
    rd_blend(RD_BLEND_LERP_AS, 128, 1); /* not added up: in a bright room that is a white blob */
    rd_test(&depth);
    rd_z_write(0);
    rd_fba(0);
    rd_sampler(RD_FILTER_LINEAR, RD_FILTER_LINEAR, RD_WRAP_CLAMP, RD_WRAP_CLAMP);
    rd_texture(soft(), RD_TEXFN_MODULATE, RD_TCC_RGBA);
    rd_frame_projected(1);
    for (i = 0; i < n; i++) {
        const ThorGhost *g = &ghosts[i];
        const float want = g->speed > 40.0f ? fminf(g->speed / 330.0f, 1.0f) : 0.0f;

        if (s_walks[i].id != g->id) {
            s_walks[i].id = g->id;
            s_walks[i].phase = s_walks[i].stride = s_walks[i].bright = 0.0f;
        }
        s_walks[i].stride += (want - s_walks[i].stride) * 0.2f;
        s_walks[i].bright += (g->bright - s_walks[i].bright) * 0.1f;
        s_walks[i].phase = fmodf(s_walks[i].phase + g->speed * TICK * 0.045f, 6.2831853f);
        figure(&dots, s_walks[i].phase, s_walks[i].stride, 1.0f, 1);
        body(&dots, g->at, g->turn, ice, s_walks[i].bright, RD_KEY(&marks[i][0], 0, 0));
        if (g->girl != 0.0f) {
            figure(&dots, s_walks[i].phase * 1.0f + 1.0f, s_walks[i].stride, 1.12f, 0);
            body(&dots, g->girlAt, g->turn, pale, s_walks[i].bright, RD_KEY(&marks[i][1], 1, 0));
        }
    }
    rd_frame_projected(0);
    rd_texture_off();
    rd_select_list(before);
}
