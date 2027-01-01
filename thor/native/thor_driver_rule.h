/*
 * thor/native/thor_driver_rule.h: when the app's own Turnip is chosen. No
 * Android in here, so that thor/tools/driver_rule_test.c runs on the PC.
 *
 * Upstream gives a driver up for good after one start that ended before 300
 * pictures were shown, which is also what closing the game early looks like.
 * A player is then left on the Adreno 740's own driver, which fills the
 * handheld's memory (issue 1 and report DSWHR, 2026-12-31), with the page to
 * change it hidden. So ours gets three starts in a row before it is given up.
 */
#ifndef ICO_THOR_DRIVER_RULE_H
#define ICO_THOR_DRIVER_RULE_H

#include <string.h>

#define THOR_DRIVER_TRIES 3

enum { THOR_DRIVER_LEAVE, THOR_DRIVER_CHOOSE };

/* ours: the app's package; before: the one it brought earlier; fresh: it was
   installed at this start; now: the setting; failed: the one upstream gave
   up; marked: the last start with ours never got going; tries: how many such
   starts in a row, kept by the caller */
static int thor_driver_rule(const char *ours, const char *before, int fresh, const char *now,
                            const char *failed, int marked, int *tries)
{
    if (now[0] != '\0' && strcmp(now, ours) != 0 && !(fresh && strcmp(now, before) == 0)) {
        return THOR_DRIVER_LEAVE; /* another driver, picked by the player */
    }
    if (fresh) {
        *tries = 0;
        return THOR_DRIVER_CHOOSE;
    }
    if (now[0] != '\0' && !marked) {
        *tries = 0; /* it ran */
        return THOR_DRIVER_LEAVE;
    }
    if (now[0] == '\0' && strcmp(failed, ours) != 0) {
        return THOR_DRIVER_CHOOSE; /* the settings were lost, not the driver */
    }
    if (*tries < THOR_DRIVER_TRIES) {
        ++*tries;
    } else if (now[0] == '\0') {
        return THOR_DRIVER_LEAVE;
    }
    /* the third start in a row that came to nothing: upstream gives it up */
    return now[0] == '\0' || *tries < THOR_DRIVER_TRIES ? THOR_DRIVER_CHOOSE : THOR_DRIVER_LEAVE;
}

#endif /* ICO_THOR_DRIVER_RULE_H */
