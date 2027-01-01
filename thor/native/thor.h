/*
 * thor/native/thor.h: our calls out of upstream's files (each marked THOR:).
 * In every build but Android's they are nothing.
 */
#ifndef ICO_THOR_H
#define ICO_THOR_H

#include <stdlib.h>

struct IcoVirtualPad;

/* where upstream's messages send a player who has a problem */
#ifdef __ANDROID__
#define THOR_ISSUES "github.com/SirTobyGirl/ICO-Dual-Screen/issues"
#else
#define THOR_ISSUES "github.com/nathanialf/ico-pc/issues"
#endif

#ifdef __ANDROID__
#ifdef __cplusplus
extern "C" {
#endif
/* host_loop.c, at the end of a step: every game thread waits. The game read
   for the lower screen, and what the lower screen asked for carried out. */
void thor_host_poll(void);
/* input_sdl.c: the buttons held on the lower screen, on top of the player's */
void thor_pad_merge(struct IcoVirtualPad *v);
/* GsBase.c: how far below the picture's middle the game draws things */
extern float thor_view_reach;
/* ZFog.c: how many times as far away the fog lies */
extern float thor_fog_distance;
/* before the first picture: a new player's mode, so that nothing is prepared twice */
void thor_mode_first(void);
/* gpu_driver_android.c, before the driver is chosen; root is its folder */
void thor_driver_offer(const char *root);
/* window_host.c and diag_host.c, when the graphics driver has stopped: the
   game closes itself then, which Android does not count as a crash, so this
   leaves word for ThorCrash.java. A file write only; any thread. */
void thor_graphics_stopped(void);
#ifdef __cplusplus
}
#endif
#else
/* on the PC: the reach from the environment, for frame dumps to try the lower picture with */
static inline void thor_host_poll(void)
{
    extern float thor_view_reach, thor_fog_distance;
    const char *reach = getenv("ICO_THOR_REACH");

    if (reach) {
        thor_view_reach = strtof(reach, NULL);
    }
    if (getenv("ICO_THOR_FOG")) {
        thor_fog_distance = strtof(getenv("ICO_THOR_FOG"), NULL);
    }
}

static inline void thor_graphics_stopped(void)
{
}

static inline void thor_pad_merge(struct IcoVirtualPad *v)
{
    (void)v;
}
#endif

#endif /* ICO_THOR_H */
