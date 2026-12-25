/*
 * thor/render/thor_lower.h: the lower picture shown on the second display
 * (Android, Vulkan). The picture is handed over with the top screen's frame
 * and shown right after it, by the thread that owns the queue. Nothing here
 * waits for the second display: a picture it has no room for is left out.
 */
#ifndef ICO_THOR_LOWER_H
#define ICO_THOR_LOWER_H

#include <stdbool.h>
#include <stdint.h>

struct VkrFrame;

/* What the lower screen shows, in parts of the top screen's picture: where
   its upper edge lies below the top picture's (1: right at its lower edge),
   its width and height, and its middle to the right of the picture's. */
typedef struct ThorViewArea {
    float down, wide, high, side;
} ThorViewArea;

/* Any thread: the lower picture on, or off (NULL). */
void thor_view_set(const ThorViewArea *area);

#ifdef __ANDROID__
/* Any thread: the second display's window (an ANativeWindow, NULL when it
   goes). Returns once the old one is out of use. */
void thor_lower_window(void *window);
bool thor_lower_open(void);
/* The recording thread: the picture that belongs to the frame being
   recorded, a VkImage that its lists leave as a transfer source. */
void thor_lower_hand(uint64_t image, uint32_t w, uint32_t h);
/* vk_swapchain.c vkr_present, after the top screen's present. */
void thor_lower_show(struct VkrFrame *f);
/* rhi_shutdown, before the device goes. */
void thor_lower_shutdown(void);
#else
/* on the PC the picture is drawn for tests alone (thor_view.c ICO_THOR_LOWER) */
static inline bool thor_lower_open(void)
{
    return true;
}

static inline void thor_lower_hand(uint64_t image, uint32_t w, uint32_t h)
{
    (void)image;
    (void)w;
    (void)h;
}

static inline void thor_lower_show(struct VkrFrame *f)
{
    (void)f;
}

static inline void thor_lower_shutdown(void) {}
#endif

#endif /* ICO_THOR_LOWER_H */
