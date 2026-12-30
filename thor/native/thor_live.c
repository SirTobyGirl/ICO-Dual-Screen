/*
 * thor/native/thor_live.c: reads the game for the lower screen. Called from
 * thor_host_poll when every game thread waits. Plain loads only, by the rules
 * of upstream's game_journal_live.c: objects are followed only while a stage
 * is there and no movie runs, and only where the table entry names itself.
 */
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "typedef.h"
#include "main.h"
#include "camera-root.h"
#include "enemy_act.h"
#include "enemy.h"
#include "fieldCollision.h"
#include "gamesys.h"
#include "gobj.h"
#include "stage_orient.h"

#include "../../port/core/region.h"
#include "../../port/platform/trace_host.h"
#include "ico_gamestate.h"
#include "thor_live.h"

extern int stageManagerFreeResourceFlag; /* common/src/StageManager.c */
extern int mpegPlay;                     /* common/src/StageManager.c */

unsigned int ico_rand_state(void); /* port/math/newlib/rand.c */
extern int RequestStageChangeSimple(int no, float speed, float wait, unsigned char r,
                                    unsigned char gr, unsigned char b); /* StageManager.c */

#define ENEMY 4
#define STAGE_PART 7 /* SOBJ: the room itself comes in these */
#define KINDS 70     /* objKindData, the largest disc's */
#define LIST_MAX 1024

static int live(const GObj *o)
{
    return o != NULL && o->self == o;
}

static int there(void)
{
    return stageManagerFreeResourceFlag == 0 && mpegPlay == 0 && live(boyGObj) &&
           GOBJ_ACT(boyGObj) != NULL;
}

static const float (*matrix(const Sub15C *d, int node))[4]
{
    return (const float (*)[4])((const char *)d->nodeMtx + (node << 6));
}

static void through(const float (*m)[4], const float *p, float out[3])
{
    int i;

    for (i = 0; i < 3; i++) {
        out[i] = m[0][i] * p[0] + m[1][i] * p[1] + m[2][i] * p[2] + m[3][i];
    }
}

/* as geometryManager.c GetRootPosition: through the object it stands on */
static void place(const GObj *o, float out[3])
{
    const Sub15C *d = o->dobj;
    const GObj *on;

    out[0] = out[1] = out[2] = 0.0f;
    if (d == NULL) {
        return;
    }
    on = d->parent.obj;
    if (live(on) && on->dobj != NULL && on->dobj->nodeMtx != 0) {
        through(matrix(on->dobj, d->parent.node), d->root.pos, out);
    } else {
        memcpy(out, d->root.pos, 3 * sizeof(float));
    }
    out[1] += d->root.height;
}

void thor_live_read(float out[THOR_VALUES])
{
    const float *camera;
    float p[3], length;
    GObj *g;
    int n = 0;

    memset(out, 0, THOR_VALUES * sizeof(float));
    out[THOR_TICK] = (float)(ico_host_main_ticks() & 0xffff);
    out[THOR_STAGE] = (float)stage_no;
    out[THOR_TITLE] = stage_no == ico_region_cur()->stage_title;
    out[THOR_MOVIE] = mpegPlay != 0;
    out[THOR_PAUSED] = (float)ico_gs_paused();
    out[THOR_SCENE] = (float)ico_gs_boy_control_off();
    out[THOR_SECONDS] = (float)ico_gs_play_seconds();
    out[THOR_WEAPON] = (float)ico_gs_weapon_kind();
    out[THOR_GAME_OVER] = gameover_layout_flag != 0;
    out[THOR_BEATEN] = (float)ico_gs_enemies_killed();
    if (!there() || out[THOR_TITLE] != 0.0f) {
        return;
    }
    out[THOR_PLAYING] = 1.0f;
    place(boyGObj, p);
    memcpy(&out[THOR_X], p, sizeof p);
    if (boyGObj->dobj != NULL && boyGObj->dobj->nodeMtx != 0) {
        const float (*m)[4] = matrix(boyGObj->dobj, 0);

        out[THOR_FACE_X] = m[1][0]; /* the hips stand on end: x is up his back, z to his side, y ahead */
        out[THOR_FACE_Z] = m[1][2];
    }
    camera = GetCameraPos();
    if (camera != NULL) {
        length = hypotf(p[0] - camera[0], p[2] - camera[2]);
        if (length > 1.0f) {
            out[THOR_CAMERA_X] = (p[0] - camera[0]) / length;
            out[THOR_CAMERA_Z] = (p[2] - camera[2]) / length;
        }
    }
    if (live(girlGObj) && GOBJ_ACT(girlGObj) != NULL) {
        out[THOR_GIRL] = ico_gs_yorda_captured() ? 3.0f : ico_gs_yorda_held() ? 2.0f : 1.0f;
        place(girlGObj, p);
        memcpy(&out[THOR_GIRL_X], p, sizeof p);
    }
    for (g = isysGObjSearchFromObjKindID_begin(ENEMY); g != NULL && n < LIST_MAX;
         g = isysGObjSearchFromObjKindID_next(g), n++) {
        out[THOR_SHADOWS] += live(g) && g->active != 0 && g->act != 0;
    }
}

size_t thor_live_check(unsigned char *out, size_t cap)
{
    const unsigned int first[2] = {ico_rand_state(), (unsigned int)stage_no};
    size_t used = sizeof first;
    GObj *g;
    int seen = 0;

    memcpy(out, first, sizeof first);
    if (!there()) {
        return used;
    }
    for (g = isysGObjGetExist_begin(); g != NULL && seen < LIST_MAX && used + 12 <= cap;
         g = isysGObjGetExist_next(g), seen++) {
        if (live(g) && g->dobj != NULL) {
            memcpy(out + used, g->dobj->root.pos, 12);
            used += 12;
        }
    }
    return used;
}

int thor_live_title(void)
{
    const int title = ico_region_cur()->stage_title;

    if (systemStatus[6] != 0 || mpegPlay != 0) {
        return 0; /* a change of stage is under way */
    }
    if (stage_no == title) {
        return 1;
    }
    if (ico_gs_paused()) {
        return -1;
    }
    if (there()) {
        RequestStageChangeSimple(title, 16.0f, 8.0f, 0, 0, 0);
    }
    return 0;
}

int thor_live_marks(ThorMark out[THOR_MARKS])
{
    GObj *g;
    float p[3];
    int n = 0, seen = 0;

    if (!there()) {
        return 0;
    }
    for (g = isysGObjGetExist_begin(); g != NULL && n < THOR_MARKS && seen < LIST_MAX;
         g = isysGObjGetExist_next(g), seen++) {
        if (!live(g) || g == boyGObj || g == girlGObj || g->active == 0 || g->dobj == NULL ||
            g->kind <= 2 || g->labelId < 0 || (g->kind == ENEMY && g->act == 0)) {
            continue;
        }
        place(g, p);
        out[n].kind = (float)g->kind;
        out[n].x = p[0];
        out[n].y = p[1];
        out[n].z = p[2];
        out[n].label = (float)g->labelId;
        n++;
    }
    return n;
}

const char *thor_live_room(void)
{
    const char *name = ico_gs_stage_name();

    return name != NULL ? name : "";
}

const char *thor_live_stage(int stage)
{
    return stage > 0 && stage < ico_region_cur()->stage_count ? stageData[stage].name : "";
}

/* the test of fieldCollision.c MakeCollisionDependGObjList */
static int solid(const GObj *g)
{
    return live(g) && g->dobj != NULL && g->dobj->colData != 0 && g->active != 0 &&
           g->labelType == 1 && g->labelId >= 0 && g->dobj->disp != 0 && g->dobj->nodeMtx != 0;
}

static unsigned int mix(unsigned int h, const void *data, size_t size)
{
    const unsigned int *w = data;
    size_t i;

    for (i = 0; i < size / 4; i++) {
        h = (h ^ w[i]) * 16777619u;
    }
    return h;
}

unsigned int thor_live_plan_key(void)
{
    unsigned int h = 2166136261u;
    GObj *g;
    int seen = 0, stage = stage_no;

    if (!there()) {
        return 0;
    }
    h = mix(h, &stage, sizeof stage);
    for (g = isysGObjGetExist_begin(); g != NULL && seen < LIST_MAX;
         g = isysGObjGetExist_next(g), seen++) {
        if (solid(g)) {
            h = mix(h, matrix(g->dobj, 0), 64);
        }
    }
    return h != 0 ? h : 1u;
}

static int put(ThorPlan *plan, int kind, int attribute, const float *corners, int n,
               const float (*m)[4], int turns)
{
    float *at;
    int i;

    if (plan->used + 3 + (size_t)n * 3 > plan->room) {
        const size_t room = plan->room != 0 ? plan->room * 2 : 65536;
        float *more = realloc(plan->data, room * sizeof(float));

        if (more == NULL) {
            return 0;
        }
        plan->data = more;
        plan->room = room;
    }
    at = plan->data + plan->used;
    at[0] = (float)kind;
    at[1] = (float)(attribute & 0xffffff);
    at[2] = (float)n;
    for (i = 0; i < n; i++) {
        const float *p = corners + (size_t)i * 4;

        if (turns) {
            through(m, p, at + 3 + i * 3);
        } else {
            at[3 + i * 3] = p[0] + m[3][0];
            at[4 + i * 3] = p[1] + m[3][1];
            at[5 + i * 3] = p[2] + m[3][2];
        }
    }
    plan->used += 3 + (size_t)n * 3;
    return 1;
}

int thor_live_plan(ThorPlan *plan)
{
    GObj *g;
    int seen = 0;

    plan->used = 0;
    if (!there()) {
        return 0;
    }
    for (g = isysGObjGetExist_begin(); g != NULL && seen < LIST_MAX;
         g = isysGObjGetExist_next(g), seen++) {
        const Sub15C *d;
        const FcColl *c;
        const FcFloorEnt *floors;
        const FcWallEnt *walls;
        int node, i, nodes;

        if (!solid(g)) {
            continue;
        }
        d = g->dobj;
        c = (const FcColl *)d->colData;
        floors = ICO_EEPTR(const FcFloorEnt *, c->fcl);
        walls = ICO_EEPTR(const FcWallEnt *, c->wcl);
        nodes = d->colPerNode != 0 ? d->nodeNum : 1;
        for (node = 0; node < nodes; node++) {
            const float (*m)[4] = matrix(d, node);

            for (i = 0; i < c->nfloor; i++) {
                const int n = floors[i].nex + 3;

                if (n < 3 || n > 4) {
                    continue;
                }
                if (!put(plan, g->kind == STAGE_PART ? THOR_FLOOR_FIXED : THOR_FLOOR_MOVES,
                         floors[i].attr, &floors[i].v[0].x, n, m, d->colRotate)) {
                    return 0;
                }
            }
            for (i = 0; i < c->count; i++) {
                if (!put(plan, THOR_WALL, walls[i].attr, walls[i].pt[0], 4, m, d->colRotate)) {
                    return 0;
                }
            }
        }
    }
    return 1;
}

int thor_live_place(int stage, float out[4])
{
    return stage >= 0 && stage < ico_region_cur()->stage_count && thor_stage_place(stage, out);
}

size_t thor_live_kinds(char *out, size_t cap)
{
    size_t at = 0;
    int i;

    for (i = 0; i < KINDS && at + 48 < cap; i++) {
        at += (size_t)snprintf(out + at, cap - at, "%d %.36s\n", i, objKindData[i].name);
    }
    return at;
}
