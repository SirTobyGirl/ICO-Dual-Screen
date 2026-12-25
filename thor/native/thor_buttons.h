/*
 * thor/native/thor_buttons.h: the button pictures of the Xbox set as caps in
 * the colours of the handheld's own A, B, X and Y.
 */
#ifndef ICO_THOR_BUTTONS_H
#define ICO_THOR_BUTTONS_H

enum { THOR_BUTTONS_UPSTREAM, THOR_BUTTONS_WHITE, THOR_BUTTONS_BLACK, THOR_BUTTONS_COLOURED };

/* The thread that draws the menus: the pictures changed over to colours, and
   upstream's own again under THOR_BUTTONS_UPSTREAM. Nothing when they are so
   already. */
void thor_buttons_use(int colours);

#endif /* ICO_THOR_BUTTONS_H */
