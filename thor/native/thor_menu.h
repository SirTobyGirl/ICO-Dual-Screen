/*
 * thor/native/thor_menu.h: which rows of upstream's Options menu a player of
 * the handheld does not get to see. The game is set up for one device, so its
 * picture, driver and touch rows stay behind the scenes (Thor-Template's
 * PRINCIPLES.md, 1 and 2). Only hidden: upstream's code behind them works on.
 * For port/ui/settings.c alone, after its own includes.
 */
#ifndef ICO_THOR_MENU_H
#define ICO_THOR_MENU_H

#include <stdlib.h>

/* 1 in the handheld's build; on the PC with ICO_THOR_MENU=1, to try it */
static int thor_only_game(void)
{
#ifdef __ANDROID__
    return 1;
#else
    static int s_on = -1;

    if (s_on < 0) {
        s_on = getenv("ICO_THOR_MENU") != NULL;
    }
    return s_on;
#endif
}

/* pausing: Options was opened from the pause menu */
static int thor_option_hidden(int opt, int link, int pausing)
{
    if (!thor_only_game()) {
        return 0;
    }
    if (opt == UI_OPT_LINK) {
        /* the Picture page keeps the PS2's own Brightness, which upstream
           shows from the pause menu only */
        return link == UI_PAGE_DISPLAY || link == UI_PAGE_EFFECTS || link == UI_PAGE_GRAPHICS ||
               link == UI_PAGE_GPU_DRIVER || link == UI_PAGE_TOUCH || link == UI_PAGE_DEVELOPER ||
               (link == UI_PAGE_PICTURE && !pausing);
    }
    switch (opt) {
    /* Picture */
    case UI_OPT_ANTI_ALIAS:
    case UI_OPT_DOWNSAMPLE:
    case UI_OPT_UPSCALE:
    case UI_OPT_UPSCALE_QUALITY:
    case UI_OPT_UPSCALE_SHARPNESS:
    case UI_OPT_FULL_HEIGHT:
    case UI_OPT_FILTER:
    case UI_OPT_FULL_PIXEL:
    case UI_OPT_CRT:
    case UI_OPT_CRT_STRENGTH:
    case UI_OPT_TONE_GAMMA:
    case UI_OPT_TONE_BRIGHTNESS:
    case UI_OPT_TONE_CONTRAST:
    case UI_OPT_TONE_SATURATION:
    case UI_OPT_TEXTURE_PACK:
    case UI_OPT_MODEL_PACK:
    /* Audio: one device, chosen by Android */
    case UI_OPT_OUTPUT:
    case UI_OPT_DEVICE:
    /* Controls: the lower screen has Button colours and Stick lights */
    case UI_OPT_BUTTON_PICTURES:
    case UI_OPT_LIGHT_BAR:
    case UI_OPT_TRIGGER_STAGES:
    case UI_OPT_KEYBOARD_P2:
    /* Gameplay: both are always on here (thor_android.c) */
    case UI_OPT_STICK_FIX:
    case UI_OPT_DOOR_FIX:
    /* Extras and reports: files a player has no use for; Save folder does the backup's work */
    case UI_OPT_EXTRAS_EXPORT_TEXTURES:
    case UI_OPT_EXTRAS_BACKUP:
    case UI_OPT_EXTRAS_RESTORE:
    case UI_OPT_REPORT_PICTURE:
    case UI_OPT_DUMP_TEXTURES:
    case UI_OPT_DUMP_MODELS:
        return 1;
    default:
        return 0;
    }
}

#endif /* ICO_THOR_MENU_H */
