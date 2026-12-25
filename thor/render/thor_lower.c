/* thor/render/thor_lower.c: see thor_lower.h. */
#include "thor_lower.h"

#ifdef __ANDROID__

#include <pthread.h>
#include <stdatomic.h>
#include <string.h>
#include "../../port/rhi/vk/vk_internal.h"
#include <vulkan/vulkan_android.h>

typedef struct ANativeWindow ANativeWindow;

/* android/native_window.h itself holds an inline that upstream's gnu89 build
   makes a function of, and with it a call Android 11 does not have */
extern void ANativeWindow_acquire(ANativeWindow *window);
extern void ANativeWindow_release(ANativeWindow *window);
extern int32_t ANativeWindow_getWidth(ANativeWindow *window);
extern int32_t ANativeWindow_getHeight(ANativeWindow *window);

#define IMAGES 8
#define TURNS 4 /* command buffers in flight */

static pthread_mutex_t s_lock = PTHREAD_MUTEX_INITIALIZER;
static ANativeWindow *s_window;
static atomic_bool s_open;

/* all below: the queue's thread, or any with s_lock while it is idle */
static VkSurfaceKHR s_surface;
static VkSwapchainKHR s_chain;
static VkImage s_images[IMAGES];
static VkSemaphore s_done[IMAGES];
static uint32_t s_count;
static VkExtent2D s_size;
static VkCommandPool s_pool;

static struct {
    VkCommandBuffer cmd;
    VkFence fence;
    VkSemaphore free; /* the display has let go of the image */
    bool used;
} s_turn[TURNS];

static uint32_t s_at;
static bool s_failed;

static void closeChain(void)
{
    VkFence busy[TURNS];
    uint32_t n = 0;
    for (int i = 0; i < TURNS; i++) {
        if (s_turn[i].used) {
            busy[n++] = s_turn[i].fence;
        }
    }
    if (n) {
        vkWaitForFences(g_vkr.device, n, busy, VK_TRUE, 1000000000ull);
    }
    if (s_chain) {
        vkDestroySwapchainKHR(g_vkr.device, s_chain, NULL);
        s_chain = VK_NULL_HANDLE;
    }
    for (uint32_t i = 0; i < IMAGES; i++) {
        if (s_done[i]) {
            vkDestroySemaphore(g_vkr.device, s_done[i], NULL);
            s_done[i] = VK_NULL_HANDLE;
        }
    }
    for (int i = 0; i < TURNS; i++) {
        /* an acquire whose picture was never drawn leaves its semaphore set */
        if (s_turn[i].free) {
            vkDestroySemaphore(g_vkr.device, s_turn[i].free, NULL);
            s_turn[i].free = VK_NULL_HANDLE;
        }
    }
    s_count = 0;
}

static void closeSurface(void)
{
    if (g_vkr.device) {
        closeChain();
    }
    if (s_surface) {
        vkDestroySurfaceKHR(g_vkr.instance, s_surface, NULL);
        s_surface = VK_NULL_HANDLE;
    }
}

static bool makeTurns(void)
{
    const VkSemaphoreCreateInfo si = {.sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
    if (!s_pool) {
        const VkCommandPoolCreateInfo pi = {
            .sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,
            .flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT,
            .queueFamilyIndex = g_vkr.queueFamily,
        };
        if (vkCreateCommandPool(g_vkr.device, &pi, NULL, &s_pool) != VK_SUCCESS) {
            return false;
        }
        for (int i = 0; i < TURNS; i++) {
            const VkCommandBufferAllocateInfo ai = {
                .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,
                .commandPool = s_pool,
                .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY,
                .commandBufferCount = 1,
            };
            const VkFenceCreateInfo fi = {.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
            if (vkAllocateCommandBuffers(g_vkr.device, &ai, &s_turn[i].cmd) != VK_SUCCESS ||
                vkCreateFence(g_vkr.device, &fi, NULL, &s_turn[i].fence) != VK_SUCCESS) {
                return false;
            }
        }
    }
    for (int i = 0; i < TURNS; i++) {
        if (!s_turn[i].free &&
            vkCreateSemaphore(g_vkr.device, &si, NULL, &s_turn[i].free) != VK_SUCCESS) {
            return false;
        }
    }
    for (uint32_t i = 0; i < s_count; i++) {
        if (vkCreateSemaphore(g_vkr.device, &si, NULL, &s_done[i]) != VK_SUCCESS) {
            return false;
        }
    }
    return true;
}

static bool openChain(void)
{
    if (!s_surface) {
        const VkAndroidSurfaceCreateInfoKHR ai = {
            .sType = VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR,
            .window = s_window,
        };
        PFN_vkCreateAndroidSurfaceKHR make = (PFN_vkCreateAndroidSurfaceKHR)vkGetInstanceProcAddr(
            g_vkr.instance, "vkCreateAndroidSurfaceKHR");
        if (!make || make(g_vkr.instance, &ai, NULL, &s_surface) != VK_SUCCESS) {
            return false;
        }
    }
    VkSurfaceCapabilitiesKHR caps;
    VkBool32 can = VK_FALSE;
    if (vkGetPhysicalDeviceSurfaceSupportKHR(g_vkr.phys, g_vkr.queueFamily, s_surface, &can) !=
            VK_SUCCESS ||
        !can ||
        vkGetPhysicalDeviceSurfaceCapabilitiesKHR(g_vkr.phys, s_surface, &caps) != VK_SUCCESS ||
        !(caps.supportedUsageFlags & VK_IMAGE_USAGE_TRANSFER_DST_BIT)) {
        return false;
    }
    VkPresentModeKHR modes[16];
    uint32_t n = 16;
    VkPresentModeKHR mode = VK_PRESENT_MODE_FIFO_KHR;
    vkGetPhysicalDeviceSurfacePresentModesKHR(g_vkr.phys, s_surface, &n, modes);
    for (uint32_t i = 0; i < n; i++) {
        if (modes[i] == VK_PRESENT_MODE_MAILBOX_KHR) {
            mode = modes[i];
        }
    }
    s_size = caps.currentExtent;
    if (s_size.width == UINT32_MAX) {
        s_size.width = (uint32_t)ANativeWindow_getWidth(s_window);
        s_size.height = (uint32_t)ANativeWindow_getHeight(s_window);
    }
    uint32_t want = caps.minImageCount + 1u;
    want = caps.maxImageCount && want > caps.maxImageCount ? caps.maxImageCount : want;
    const VkSwapchainCreateInfoKHR ci = {
        .sType = VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR,
        .surface = s_surface,
        .minImageCount = want,
        .imageFormat = VK_FORMAT_R8G8B8A8_UNORM,
        .imageColorSpace = VK_COLOR_SPACE_SRGB_NONLINEAR_KHR,
        .imageExtent = s_size,
        .imageArrayLayers = 1,
        .imageUsage = VK_IMAGE_USAGE_TRANSFER_DST_BIT,
        .imageSharingMode = VK_SHARING_MODE_EXCLUSIVE,
        .preTransform = caps.supportedTransforms & VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR
                            ? VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR
                            : caps.currentTransform,
        .compositeAlpha = caps.supportedCompositeAlpha & VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR
                              ? VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR
                              : VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR,
        .presentMode = mode,
        .clipped = VK_TRUE,
    };
    if (vkCreateSwapchainKHR(g_vkr.device, &ci, NULL, &s_chain) != VK_SUCCESS) {
        s_chain = VK_NULL_HANDLE;
        return false;
    }
    s_count = IMAGES;
    const VkResult r = vkGetSwapchainImagesKHR(g_vkr.device, s_chain, &s_count, s_images);
    VKR_LOG("thor: the lower screen: %ux%u, %u images, %s", s_size.width, s_size.height, s_count,
            mode == VK_PRESENT_MODE_MAILBOX_KHR ? "mailbox" : "fifo");
    return r == VK_SUCCESS && makeTurns();
}

void thor_lower_window(void *window)
{
    pthread_mutex_lock(&s_lock);
    if (window != s_window) {
        closeSurface();
        if (s_window) {
            ANativeWindow_release(s_window);
        }
        s_window = window;
        if (window) {
            ANativeWindow_acquire(s_window);
        }
    }
    s_failed = false;
    atomic_store(&s_open, window != NULL);
    pthread_mutex_unlock(&s_lock);
}

bool thor_lower_open(void)
{
    return atomic_load(&s_open);
}

void thor_lower_hand(uint64_t image, uint32_t w, uint32_t h)
{
    VkrFrame *f = vkr_cur_frame();
    f->thorImage = image;
    f->thorW = w;
    f->thorH = h;
}

static void barrier(VkCommandBuffer cmd, VkImage image, VkImageLayout from, VkImageLayout to,
                    VkAccessFlags wrote, VkAccessFlags next)
{
    const VkImageMemoryBarrier b = {
        .sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
        .srcAccessMask = wrote,
        .dstAccessMask = next,
        .oldLayout = from,
        .newLayout = to,
        .srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
        .dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
        .image = image,
        .subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1},
    };
    vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0,
                         NULL, 0, NULL, 1, &b);
}

/* false: the swapchain no longer fits its window */
static bool show(VkImage from, uint32_t w, uint32_t h)
{
    const uint32_t k = s_at % TURNS;
    if (s_turn[k].used && vkGetFenceStatus(g_vkr.device, s_turn[k].fence) != VK_SUCCESS) {
        return true; /* the GPU is four pictures behind: this one is left out */
    }
    uint32_t i = 0;
    VkResult r =
        vkAcquireNextImageKHR(g_vkr.device, s_chain, 0, s_turn[k].free, VK_NULL_HANDLE, &i);
    if (r == VK_NOT_READY || r == VK_TIMEOUT) {
        return true;
    }
    if (r != VK_SUCCESS && r != VK_SUBOPTIMAL_KHR) {
        return false;
    }
    const VkCommandBuffer cmd = s_turn[k].cmd;
    const VkCommandBufferBeginInfo bi = {
        .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO,
        .flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT,
    };
    if (s_turn[k].used) {
        vkResetFences(g_vkr.device, 1, &s_turn[k].fence);
    }
    vkBeginCommandBuffer(cmd, &bi);
    /* the hand-over's copy, in the frame's list before this on the queue */
    barrier(cmd, from, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
            VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT);
    barrier(cmd, s_images[i], VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 0,
            VK_ACCESS_TRANSFER_WRITE_BIT);
    const VkImageBlit area = {
        .srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1},
        .srcOffsets = {{0, 0, 0}, {(int32_t)w, (int32_t)h, 1}},
        .dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1},
        .dstOffsets = {{0, 0, 0}, {(int32_t)s_size.width, (int32_t)s_size.height, 1}},
    };
    vkCmdBlitImage(cmd, from, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, s_images[i],
                   VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &area, VK_FILTER_LINEAR);
    barrier(cmd, s_images[i], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR,
            VK_ACCESS_TRANSFER_WRITE_BIT, 0);
    vkEndCommandBuffer(cmd);
    const VkPipelineStageFlags stage = VK_PIPELINE_STAGE_TRANSFER_BIT;
    const VkSubmitInfo si = {
        .sType = VK_STRUCTURE_TYPE_SUBMIT_INFO,
        .waitSemaphoreCount = 1,
        .pWaitSemaphores = &s_turn[k].free,
        .pWaitDstStageMask = &stage,
        .commandBufferCount = 1,
        .pCommandBuffers = &cmd,
        .signalSemaphoreCount = 1,
        .pSignalSemaphores = &s_done[i],
    };
    s_turn[k].used = vkQueueSubmit(g_vkr.queue, 1, &si, s_turn[k].fence) == VK_SUCCESS;
    if (!s_turn[k].used) {
        return false;
    }
    s_at++;
    const VkPresentInfoKHR pi = {
        .sType = VK_STRUCTURE_TYPE_PRESENT_INFO_KHR,
        .waitSemaphoreCount = 1,
        .pWaitSemaphores = &s_done[i],
        .swapchainCount = 1,
        .pSwapchains = &s_chain,
        .pImageIndices = &i,
    };
    r = vkQueuePresentKHR(g_vkr.queue, &pi);
    return r == VK_SUCCESS || r == VK_SUBOPTIMAL_KHR;
}

void thor_lower_show(struct VkrFrame *f)
{
    const uint64_t image = f->thorImage;
    f->thorImage = 0;
    if (!image || !atomic_load(&s_open)) {
        return;
    }
    if (pthread_mutex_trylock(&s_lock) != 0) {
        return; /* the window is changing */
    }
    if (s_window && !s_failed) {
        if (!s_chain && !openChain()) {
            VKR_LOG("thor: the lower screen could not be opened");
            closeSurface();
            s_failed = true;
        } else if (!show((VkImage)image, f->thorW, f->thorH)) {
            closeChain(); /* made again with the next picture */
        }
    }
    pthread_mutex_unlock(&s_lock);
}

void thor_lower_shutdown(void)
{
    pthread_mutex_lock(&s_lock);
    closeSurface();
    if (s_pool) {
        for (int i = 0; i < TURNS; i++) {
            vkDestroyFence(g_vkr.device, s_turn[i].fence, NULL);
        }
        vkDestroyCommandPool(g_vkr.device, s_pool, NULL);
        s_pool = VK_NULL_HANDLE;
        memset(s_turn, 0, sizeof(s_turn));
    }
    pthread_mutex_unlock(&s_lock);
}

#endif /* __ANDROID__ */
