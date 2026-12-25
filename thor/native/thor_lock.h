/*
 * thor/native/thor_lock.h: two devices playing one game over the internet.
 *
 * Both run the whole game from the same save state and give it the same two
 * pads at every Main tick: the host's for Ico, the guest's for Yorda (the
 * game's own two-player mode). Only pads travel, each a few ticks ahead of
 * the tick it is for; a device that has not got the other's pad yet lets the
 * game wait while its picture goes on. What the game computes depends on
 * nothing else (docs/THOR_PORT.md, "Playing together").
 *
 * The transport carries whole messages of up to THOR_LOCK_MESSAGE bytes, in
 * order.
 */
#ifndef ICO_THOR_LOCK_H
#define ICO_THOR_LOCK_H

#include <stddef.h>
#include <stdint.h>

#include "../../port/input/pad_script.h" /* IcoPadFrame */

#define THOR_LOCK_MESSAGE 32768

/* The hooks in upstream's files; NULL while nobody plays together.
   main_host.c: hold before a step, 1 to leave it out; more after it.
   pad_host.c: the port's pad for this tick, 0 for the live one (out NULL:
   only the answer). */
typedef int (*ThorHostHold)(void);
typedef void (*ThorHostMore)(void);
typedef int (*ThorPadFrame)(int port, IcoPadFrame *out);
extern ThorHostHold thor_host_hold;
extern ThorHostMore thor_host_more;
extern ThorPadFrame thor_pad_frame;
int thor_pad_modes(int set); /* pad_host.c */

typedef enum ThorLockStep {
    THOR_LOCK_OFF,
    THOR_LOCK_SAVING,  /* host: to the pause menu, then the state */
    THOR_LOCK_SENDING, /* the state on its way, or being loaded */
    THOR_LOCK_PLAYING
} ThorLockStep;

/* The transport's way out; called on the game's thread, must not wait. */
typedef void (*ThorLockSend)(const void *message, size_t size);

/* Any thread. begin: the other device is there; delay: how many ticks ahead
   the pads go (the host's counts). end: the game goes on alone. */
void thor_lock_begin(int host, int delay, ThorLockSend send);
void thor_lock_end(void);
/* Any thread: a message from the other device. */
void thor_lock_take(const void *message, size_t size);

typedef struct ThorLockStatus {
    ThorLockStep step;
    int host, waiting;  /* waiting: the other's pad is late just now */
    int percent;        /* of the state, while SENDING */
    unsigned int waits; /* steps the game had to wait */
    unsigned int apart; /* checks at which the two games were not the same */
    char trouble[160];  /* why the last game together ended; "" */
} ThorLockStatus;

void thor_lock_status(ThorLockStatus *out);

#endif /* ICO_THOR_LOCK_H */
