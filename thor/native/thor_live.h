/*
 * thor/native/thor_live.h: the game as the lower screen sees it. thor_live.c
 * reads it (built with the game's record layout), thor_android.c hands it to
 * Java. Reads only.
 */
#ifndef ICO_THOR_LIVE_H
#define ICO_THOR_LIVE_H

#include <stddef.h>

/* the order is ThorState.java's */
enum {
    THOR_TICK,
    THOR_PLAYING, /* the boy is there, no movie, no stage being changed */
    THOR_STAGE,
    THOR_TITLE,
    THOR_MOVIE,
    THOR_PAUSED,
    THOR_SCENE, /* a scene holds the boy */
    THOR_X,
    THOR_Y,
    THOR_Z,
    THOR_FACE_X, /* where he looks */
    THOR_FACE_Z,
    THOR_CAMERA_X, /* where the camera looks */
    THOR_CAMERA_Z,
    THOR_GIRL, /* 0 not here, 1 here, 2 hand in hand, 3 carried off */
    THOR_GIRL_X,
    THOR_GIRL_Y,
    THOR_GIRL_Z,
    THOR_WEAPON,
    THOR_SECONDS, /* play time */
    THOR_FLOOR,   /* the number of the floor plan below */
    THOR_LIGHT,   /* upstream's light bar colour, 0xRRGGBB */
    THOR_CAN_SAVE_STATE,
    THOR_GAME_OVER,
    THOR_SHADOWS, /* how many are in the room */
    THOR_BEATEN,  /* how many he has beaten since the start of the app */
    THOR_VALUES
};

/* something to mark on the map: its kind (GObj.kind), place and label */
typedef struct ThorMark {
    float kind, x, y, z, label;
} ThorMark;

#define THOR_MARKS 64

/* a plan of the room: floors and walls one after the other, each
   { kind, attribute, corners, x y z of each corner } */
enum {
    THOR_FLOOR_FIXED = 0,
    THOR_FLOOR_MOVES = 1, /* not the room's own: a crate, a lever, a pool */
    THOR_WALL = 2
};

typedef struct ThorPlan {
    float *data;
    size_t used, room;
} ThorPlan;

void thor_live_read(float out[THOR_VALUES]);
/* what two games played together must agree on: the random numbers, the
   room, and where everybody is; the bytes used */
#define THOR_CHECK_BYTES 4096
size_t thor_live_check(unsigned char *out, size_t cap);
/* asks for the title as upstream's test rooms do; 1 there, -1 the game is
   paused and must not be, 0 on the way */
int thor_live_title(void);
int thor_live_marks(ThorMark out[THOR_MARKS]);
/* the room's own name as the game holds it, "st09a (WINDMILL)" */
const char *thor_live_room(void);
const char *thor_live_stage(int stage);
/* a number that changes when the plan would */
unsigned int thor_live_plan_key(void);
/* 1 when the whole room fitted into memory */
int thor_live_plan(ThorPlan *plan);
/* where the room lies in the castle: turn, x, y, z; 0 when the game does not say */
int thor_live_place(int stage, float out[4]);
/* development: the names of the object kinds, one a line */
size_t thor_live_kinds(char *out, size_t cap);

#endif /* ICO_THOR_LIVE_H */
