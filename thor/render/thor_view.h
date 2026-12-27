/*
 * thor/render/thor_view.h: the lower screen's picture of the scene.
 *
 * The game's frame is recorded once and drawn from a list (port/render/rd.h),
 * so the part of the scene below the top screen can be drawn from the same
 * list: a copy of the frame whose projections look a number of GS rows
 * further down, replayed into textures of its own. The game, the recorded
 * frame and the top screen's picture are as without it, and the frame's
 * visibility test then leaves out what the lower window does not see.
 */
#ifndef ICO_THOR_VIEW_H
#define ICO_THOR_VIEW_H

#include <stdbool.h>
#include "rd_internal.h"
#include "thor_lower.h"

/* rd_replay.c rd__replay_frame_here, at its start, on the thread that draws:
   before a picture that is presented, the lower one is drawn. Returns the
   frame to draw: f, or under the replay tool's ICO_THOR_VIEW_Y the moved one. */
const RdFrame *thor_view_before(const RdFrame *f, int keep, bool present);

/* The lower picture is being drawn now: what the renderer leaves out for the top one alone must be drawn. */
bool thor_view_inside(void);

/* rd_present.c rd__present_record, outside a pass: the lower picture just
   drawn copied for the lower screen, crop texels left out at each side as
   the top one's are. */
void thor_view_record(RhiCommandList cl, float crop);

#endif /* ICO_THOR_VIEW_H */
