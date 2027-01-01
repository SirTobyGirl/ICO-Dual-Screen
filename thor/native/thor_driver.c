/*
 * thor/native/thor_driver.c: the Turnip package that comes with the app.
 *
 * On the Adreno 740's own driver every pipeline keeps about 24 MB of GPU
 * memory (upstream's issue 215): a few minutes of play fill the handheld,
 * and it goes down. Turnip has no such cost. ThorDriver.java puts the
 * app's package beside the drivers folder; here it is installed and chosen
 * by upstream's own means, never over a driver the player picked, and given
 * up only after three starts in a row (thor_driver_rule.h).
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/system_properties.h>
#include <unistd.h>

#include "config.h"
#include "gpu_driver.h"
#include "host_config.h"
#include "thor.h"
#include "thor_driver_rule.h"

#define KEY_DRIVER "video.gpu_driver"
#define KEY_FAILED "video.gpu_driver_failed"

/* one short line of a file of ours; empty without it */
static void line_read(const char *path, char *out, size_t n)
{
    FILE *f = fopen(path, "r");

    out[0] = '\0';
    if (f == NULL) {
        return;
    }
    if (fgets(out, (int)n, f) == NULL) {
        out[0] = '\0';
    }
    out[strcspn(out, "\n")] = '\0';
    fclose(f);
}

static void line_write(const char *path, const char *text)
{
    FILE *f = fopen(path, "w");

    if (f == NULL) {
        fprintf(stderr, "thor: %s could not be written\n", path);
        return;
    }
    fprintf(f, "%s\n", text);
    fclose(f);
}

static const char *setting(const char *key)
{
    const char *s = ico_config_get_string(key, "");

    return s != NULL ? s : "";
}

/* the app's package, when this start is the first with it */
static int unpack(const char *root, char *folder, size_t n)
{
    char zip[1100], why[256] = "", api[PROP_VALUE_MAX] = "";
    int ok;

    snprintf(zip, sizeof(zip), "%s/../thor-turnip.zip", root);
    if (access(zip, F_OK) != 0) {
        return 0;
    }
    __system_property_get("ro.build.version.sdk", api);
    ok = ico_gpu_driver_install_zip(root, zip, atoi(api), folder, n, why, sizeof(why)) ==
         ICO_GPU_DRIVER_OK;
    if (!ok) {
        fprintf(stderr, "thor: the app's Turnip was not installed: %s\n", why);
    }
    remove(zip);
    return ok;
}

void thor_driver_offer(const char *root)
{
    char mark[1100], count[1100], at[1300], before[160], ours[160], text[16];
    int fresh, marked, tries, choose;

    thor_mode_first();
    if (root == NULL || access("/sys/class/kgsl/kgsl-3d0", F_OK) != 0) {
        return;
    }
    snprintf(mark, sizeof(mark), "%s/../thor-turnip.name", root);
    snprintf(count, sizeof(count), "%s/../thor-turnip.tries", root); /* ThorMemory deletes it */
    line_read(mark, before, sizeof(before));
    fresh = unpack(root, ours, sizeof(ours));
    if (!fresh) {
        snprintf(ours, sizeof(ours), "%s", before);
    }
    snprintf(at, sizeof(at), "%s/%s", root, ours);
    if (ours[0] == '\0' || access(at, F_OK) != 0) {
        fprintf(stderr, "thor: the app's Turnip is not here\n");
        return;
    }
    line_read(count, text, sizeof(text));
    tries = atoi(text);
    marked = ico_gpu_driver_trial_crashed(root, ours);
    choose = thor_driver_rule(ours, before, fresh, setting(KEY_DRIVER), setting(KEY_FAILED), marked,
                              &tries) == THOR_DRIVER_CHOOSE;
    /* for a crash report: why this start has the driver it has */
    fprintf(stderr, "thor: graphics driver: ours %s%s, set \"%s\", given up \"%s\"%s, %d of %d tries: %s\n",
            ours, fresh ? " (new)" : "", setting(KEY_DRIVER), setting(KEY_FAILED),
            marked ? ", the last start did not get going" : "", tries, THOR_DRIVER_TRIES,
            choose ? "ours chosen" : "left as it is");
    snprintf(text, sizeof(text), "%d", tries);
    line_write(count, text);
    if (choose) {
        ico_gpu_driver_trial_ok(root); /* or upstream gives it up at once */
        ico_config_set_string(KEY_DRIVER, ours);
        ico_config_set_string(KEY_FAILED, "");
        if (ico_config_save() != 0) {
            fprintf(stderr, "thor: the settings could not be written\n");
        }
    }
    if (fresh) {
        line_write(mark, ours);
    }
}

void thor_graphics_stopped(void)
{
    char dir[1024], path[1100];

    if (ico_host_logs_dir(dir, sizeof(dir)) == 0) {
        snprintf(path, sizeof(path), "%s/thor-graphics-stopped", dir);
        line_write(path, "the graphics driver stopped responding");
    }
}
