/* cc -Wall -Wextra -o /tmp/t thor/tools/driver_rule_test.c && /tmp/t */
#include <stdio.h>

#include "../native/thor_driver_rule.h"

static int s_bad;

static void is(const char *what, int got, int want)
{
    if (got != want) {
        printf("WRONG %s: %d, not %d\n", what, got, want);
        s_bad++;
    }
}

int main(void)
{
    int t = 0, starts;

    is("first start", thor_driver_rule("B", "", 1, "", "", 0, &t), 1);
    is("it runs", thor_driver_rule("B", "B", 0, "B", "", 0, &t), 0);
    is("closed early once", thor_driver_rule("B", "B", 0, "B", "", 1, &t), 1);
    is("one counted", t, 1);
    is("then it runs", thor_driver_rule("B", "B", 0, "B", "", 0, &t), 0);
    is("forgotten", t, 0);
    /* never gets going: given up at the third, and left alone after */
    for (starts = 1; thor_driver_rule("B", "B", 0, "B", "", 1, &t) && starts < 9; starts++) {
    }
    is("given up at", starts, 3);
    is("left alone", thor_driver_rule("B", "B", 0, "", "B", 0, &t), 0);
    /* cannot be loaded: upstream clears the setting each time */
    t = 0;
    for (starts = 0; thor_driver_rule("B", "B", 0, "", "B", 0, &t) && starts < 9; starts++) {
    }
    is("loaded again", starts, 3);
    /* who is on the built-in driver today: an update of the app brings ours back, same version or not */
    t = 3;
    is("update, same Turnip", thor_driver_rule("B", "B", 1, "", "B", 1, &t), 1);
    is("counts anew", t, 0);
    is("update, newer Turnip", thor_driver_rule("C", "B", 1, "B", "", 0, &t), 1);
    is("settings lost", thor_driver_rule("B", "B", 0, "", "", 0, &t), 1);
    is("the player's own", thor_driver_rule("B", "B", 0, "X", "", 0, &t), 0);
    is("the player's own, update", thor_driver_rule("B", "B", 1, "X", "", 0, &t), 0);
    puts(s_bad ? "FAILED" : "driver rule: all right");
    return s_bad != 0;
}
