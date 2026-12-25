/*
 * thor/render/thor_ghosts.h: others in the same room, drawn as figures of
 * light. They are added to the picture alone: the game knows nothing of them.
 */
#ifndef ICO_THOR_GHOSTS_H
#define ICO_THOR_GHOSTS_H

#define THOR_GHOSTS 8

typedef struct ThorGhost {
    float id;     /* the same from tick to tick */
    float at[3];  /* his root, as thor_live.c's place */
    float turn;   /* radians, as atan2(face x, face z) */
    float speed;  /* units a second */
    float bright; /* 0 to 1 */
    float girl;   /* 1: Yorda is with him, at: */
    float girlAt[3];
} ThorGhost;

/* Any thread: all that are to be seen from now on. */
void thor_ghosts_set(const ThorGhost *ghosts, int n);
/* DisplayList.c, before the tick's lists are closed. */
void thor_ghosts_draw(void);

#endif /* ICO_THOR_GHOSTS_H */
