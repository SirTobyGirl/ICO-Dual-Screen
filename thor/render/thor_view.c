/* thor/render/thor_view.c: see thor_view.h. */
#include "thor_view.h"

#include <math.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include "rd_mesh.h"
#include "rhi_native.h"
#include "thor_lower.h"

/* list 11 on: the menus, the subtitles and the fades (rd.h "Lists") */
#define FIRST_2D_LIST 11

/* pictures handed over, each its own until the GPU is done with it */
#define HANDS (RHI_FRAMES_IN_FLIGHT + 2)

static pthread_mutex_t s_lock = PTHREAD_MUTEX_INITIALIZER;
static ThorViewArea s_wanted; /* high 0: off */
static ThorViewArea s_area;   /* the drawing thread's */

static struct {
    RhiTexture tex;
    RhiState state;
    uint32_t w, h;
} s_hand[HANDS];

static uint32_t s_handAt;
static bool s_fresh;                      /* drawn and not handed over yet */
static RdFrame s_frame;                   /* the moved copy */
static RdTargetRec s_own[RD_MAX_TARGETS]; /* the lower picture's textures, by target */
static bool s_drawn, s_inside;

void thor_view_set(const ThorViewArea *area)
{
    pthread_mutex_lock(&s_lock);
    memset(&s_wanted, 0, sizeof(s_wanted));
    if (area) {
        s_wanted = *area;
    }
    pthread_mutex_unlock(&s_lock);
}

/* ------------------------------------------------------- the moved frame */

static bool grow(void **p, uint32_t *cap, uint32_t n, size_t size)
{
    if (n > *cap) {
        void *q = realloc(*p, (size_t)n * size);
        if (!q) {
            return false;
        }
        *p = q;
        *cap = n;
    }
    return true;
}

static bool copyFrame(const RdFrame *f)
{
    RdFrame old = s_frame;
    s_frame = *f;
    s_frame.tempCount = 0; /* the recorded frame owns them */
    s_frame.serial = 0;
    s_frame.payload = old.payload;
    s_frame.payloadCap = old.payloadCap;
    bool ok = grow((void **)&s_frame.payload, &s_frame.payloadCap, f->payloadSize, 1);
    for (int l = 0; l < RD_LIST_COUNT; l++) {
        RdCmdList *o = &s_frame.lists[l];
        const uint32_t n = f->lists[l].count;
        *o = old.lists[l];
        ok = grow((void **)&o->cmds, &o->cap, n, sizeof(RdCmd)) && ok;
        o->count = ok ? n : 0;
        if (ok && n) {
            memcpy(o->cmds, f->lists[l].cmds, (size_t)n * sizeof(RdCmd));
        }
    }
    if (ok && f->payloadSize) {
        memcpy(s_frame.payload, f->payload, f->payloadSize);
    }
    return ok;
}

/* a matrix to the GS window (four columns; the window's y is y / w) */
static void moveMatrix(float (*m)[4], float rows)
{
    for (int c = 0; c < 4; c++) {
        m[c][1] -= rows * m[c][3];
    }
}

static void moveVu(const RdCmd *c, float rows)
{
    if (c->u[2] < sizeof(RdVuPayload) + sizeof(RdVuBlock)) {
        return;
    }
    float (*m)[4] = (float (*)[4])(void *)(s_frame.payload + c->u[1] + sizeof(RdVuPayload));
    moveMatrix(m + 4, rows); /* world to window: the skinned draws' */
    if (c->type != RDC_SKINNED) {
        moveMatrix(m + 16, rows); /* the draw's own */
    }
}

static void moveVertices(uint32_t at, uint32_t n, int32_t dy)
{
    RdScreenVtx *v = (RdScreenVtx *)(void *)(s_frame.payload + at);
    for (uint32_t i = 0; i < n; i++) {
        v[i].y -= dy;
    }
}

/* a fade over the whole picture, not a menu's part, a text or a film bar */
static bool coversAll(const RdCmd *c)
{
    const RdScreenVtx *v = (const RdScreenVtx *)(const void *)(s_frame.payload + c->u[0]);
    int32_t top = INT32_MAX, bottom = INT32_MIN;
    for (uint32_t i = 0; i < c->u[1]; i++) {
        top = v[i].y < top ? v[i].y : top;
        bottom = v[i].y > bottom ? v[i].y : bottom;
    }
    const int32_t half = (int32_t)s_frame.gsH * 8;
    return top <= 2048 * 16 - half && bottom >= 2048 * 16 + half;
}

/* f looking rows further down: the draws of the scene moved, the passes over
   the whole picture as they are, the menus and the text left out */
static const RdFrame *moved(const RdFrame *f, float rows)
{
    if (!copyFrame(f)) {
        return NULL;
    }
    const int32_t dy = (int32_t)lrintf(rows * 16.0f);
    rows = (float)dy / 16.0f;
    for (int l = 0; l < RD_LIST_COUNT; l++) {
        for (uint32_t i = 0; i < s_frame.lists[l].count; i++) {
            RdCmd *c = &s_frame.lists[l].cmds[i];
            switch (c->type) {
            case RDC_MESH:
            case RDC_SKINNED:
            case RDC_GRID:
            case RDC_PARTICLES:
                if (c->b[3] == 0 && c->b[6] == 0) { /* not a reflection's own camera */
                    moveVu(c, rows);
                }
                break;
            case RDC_SCREEN:
                if (c->b[4] == RD_SCREEN_FRAME_CAMERA) {
                    moveVertices(c->u[0], c->u[1], dy);
                } else if (l >= FIRST_2D_LIST && !coversAll(c)) {
                    c->type = RDC_NOP;
                }
                break;
            case RDC_SHADOW_STRIP:
                if (c->b[0] == RD_SHADOW_TRIS && c->b[1] == RD_SHADOW_FRAME_CAMERA) {
                    moveVertices(c->u[1], c->u[0] + c->u[3], dy);
                }
                break;
            case RDC_OVERLAY_TEXT:
                c->type = RDC_NOP;
                break;
            default:
                break;
            }
        }
    }
    return &s_frame;
}

/* ----------------------------------------------------- the own textures */

/* the textures of a and b change places; what describes the target stays */
static void exchange(RdTargetRec *a, RdTargetRec *b)
{
#define SWAP(field)                                                                                \
    do {                                                                                           \
        __typeof__(a->field) t = a->field;                                                         \
        a->field = b->field;                                                                       \
        b->field = t;                                                                              \
    } while (0)
    SWAP(color);
    SWAP(depth);
    SWAP(snap);
    SWAP(colorState);
    SWAP(depthState);
    SWAP(snapState);
    SWAP(depthSampled);
    SWAP(dstUsage);
    SWAP(uintView);
    SWAP(clearPending);
    SWAP(tw);
    SWAP(th);
    SWAP(format);
#undef SWAP
}

/* the lower picture's textures in the targets' places, made where the
   target is new or has changed */
static bool take(void)
{
    bool ok = true;
    for (uint32_t i = 0; i < RD_MAX_TARGETS; i++) {
        RdTargetRec *t = &g_rd.targets[i], *o = &s_own[i];
        if (!t->live || !t->color.id) {
            continue;
        }
        if (o->color.id && (o->tw != t->tw || o->th != t->th || o->format != t->format ||
                            (o->depth.id != 0) != (t->depth.id != 0))) {
            rd__target_destroy_gpu(o);
        }
        const bool make = !o->color.id;
        o->tw = t->tw;
        o->th = t->th;
        o->format = t->format;
        exchange(t, o);
        if (make) {
            ok = rd__target_create_gpu(t, "lower") && ok;
            t->clearPending = 1;
        }
    }
    return ok;
}

static void giveBack(void)
{
    for (uint32_t i = 0; i < RD_MAX_TARGETS; i++) {
        RdTargetRec *t = &g_rd.targets[i], *o = &s_own[i];
        if (t->live && o->color.id) {
            exchange(t, o);
        }
    }
}

static void freeOwn(void)
{
    for (uint32_t i = 0; i < RD_MAX_TARGETS; i++) {
        rd__target_destroy_gpu(&s_own[i]);
    }
    for (uint32_t i = 0; i < HANDS; i++) {
        rd__retire_texture(s_hand[i].tex);
        s_hand[i].tex = (RhiTexture){0};
    }
    s_drawn = s_fresh = false;
}

void thor_view_record(RhiCommandList cl, float crop)
{
    RdTargetRec *t = &s_own[RD_TARGET_DISPLAY];
    if (!s_fresh || !t->color.id) {
        return;
    }
    s_fresh = false;
    const float whole = (float)t->tw - 2.0f * crop, high = (float)t->th;
    const float left = crop + whole * (0.5f + s_area.side - s_area.wide * 0.5f);
    const int32_t x0 = left > 0.0f ? (int32_t)lrintf(left) : 0;
    int32_t x1 = (int32_t)lrintf(left + whole * s_area.wide),
            y1 = (int32_t)lrintf(high * s_area.high);
    x1 = x1 > (int32_t)t->tw ? (int32_t)t->tw : x1;
    y1 = y1 > (int32_t)t->th ? (int32_t)t->th : y1;
    if (x1 <= x0 || y1 <= 0) {
        return;
    }
    const uint32_t w = (uint32_t)(x1 - x0), h = (uint32_t)y1, k = s_handAt++ % HANDS;
    if (!s_hand[k].tex.id || s_hand[k].w != w || s_hand[k].h != h) {
        rd__retire_texture(s_hand[k].tex);
        s_hand[k].tex = rhi_create_texture(&(RhiTextureDesc){
            w, h, 1, t->format, RHI_TEX_COPY_SRC | RHI_TEX_COPY_DST, "lower hand-over", 0});
        s_hand[k].state = RHI_STATE_UNDEFINED;
        s_hand[k].w = w;
        s_hand[k].h = h;
    }
    RhiNativeTexture n;
    if (!s_hand[k].tex.id || !rhi_native_texture(s_hand[k].tex, &n) ||
        n.kind != RHI_NATIVE_VULKAN) {
        return;
    }
    rd__transition(cl, t->color, &t->colorState, RHI_STATE_COPY_SRC);
    rd__transition(cl, s_hand[k].tex, &s_hand[k].state, RHI_STATE_COPY_DST);
    rhi_cmd_copy_texture(cl, t->color, (RhiRect){x0, 0, w, h}, s_hand[k].tex, 0, 0);
    rd__transition(cl, s_hand[k].tex, &s_hand[k].state, RHI_STATE_COPY_SRC);
    thor_lower_hand(n.image, w, h);
}

/* ------------------------------------------------------------- the hook */

bool thor_view_inside(void)
{
    return s_inside;
}

const RdFrame *thor_view_before(const RdFrame *f, int keep, bool present)
{
    static float s_tool = -1.0f; /* the replay tool draws the moved picture alone */
    if (s_tool < 0.0f) {
        const char *e = getenv("ICO_THOR_VIEW_Y");
        s_tool = e ? strtof(e, NULL) : 0.0f;
        if (getenv("ICO_THOR_LOWER")) { /* a test's: the lower picture drawn along, as on a Thor */
            thor_view_set(&(ThorViewArea){1.274f, 0.566f, 0.877f, 0.0f});
        }
    }
    if (s_inside || !f) {
        return f;
    }
    if (s_tool > 0.0f) {
        const RdFrame *m = f->hasCamera && !keep ? moved(f, s_tool) : NULL;
        return m ? m : f;
    }
    pthread_mutex_lock(&s_lock);
    s_area = s_wanted;
    pthread_mutex_unlock(&s_lock);
    if (s_area.high <= 0.0f || !thor_lower_open()) {
        if (s_drawn) {
            freeOwn();
        }
        return f;
    }
    if (!present || keep || !f->hasCamera) {
        return f; /* the lower picture stays as it is, as the top one does */
    }
    const RdFrame *m = moved(f, s_area.down * (float)f->gsH);
    if (m) {
        s_inside = true;
        const bool have = take();
        const bool ok = have && rd__replay_frame_here(m, 0, false);
        giveBack();
        s_inside = false;
        s_drawn = ok || s_drawn;
        s_fresh = ok;
    }
    return f;
}
