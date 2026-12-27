/*
 * thor/native/thor_driver.c: the Turnip package that comes with the app.
 *
 * On the Adreno 740's own driver every pipeline keeps about 24 MB of GPU
 * memory (upstream's issue 215): a few minutes of play fill the handheld,
 * and it goes down. Turnip has no such cost. ThorDriver.java puts the
 * app's package beside the drivers folder; here it is installed and chosen
 * by upstream's own means, once for each package, and never over a driver
 * the player picked. A Turnip that fails is left as upstream leaves any.
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/system_properties.h>
#include <unistd.h>

#include "config.h"
#include "gpu_driver.h"
#include "thor.h"

#define KEY_DRIVER "video.gpu_driver"

void thor_driver_offer(const char *root)
{
    char zip[1100], mark[1100], before[160] = "", folder[160], why[256] = "";
    char api[PROP_VALUE_MAX] = "";
    const char *now;
    FILE *f;

    thor_mode_first();
    if (root == NULL || access("/sys/class/kgsl/kgsl-3d0", F_OK) != 0) {
        return;
    }
    snprintf(zip, sizeof(zip), "%s/../thor-turnip.zip", root);
    snprintf(mark, sizeof(mark), "%s/../thor-turnip.name", root);
    if (access(zip, F_OK) != 0) {
        return;
    }
    __system_property_get("ro.build.version.sdk", api);
    if (ico_gpu_driver_install_zip(root, zip, atoi(api), folder, sizeof(folder), why,
                                   sizeof(why)) != ICO_GPU_DRIVER_OK) {
        fprintf(stderr, "thor: the app's Turnip was not installed: %s\n", why);
        remove(zip);
        return;
    }
    remove(zip);
    if ((f = fopen(mark, "r")) != NULL) {
        if (fgets(before, sizeof(before), f) != NULL) {
            before[strcspn(before, "\n")] = '\0';
        }
        fclose(f);
    }
    now = ico_config_get_string(KEY_DRIVER, "");
    /* the first package, or the player stayed with the one before it */
    if (before[0] == '\0' ? now == NULL || now[0] == '\0'
                          : now != NULL && strcmp(now, before) == 0) {
        ico_config_set_string(KEY_DRIVER, folder);
        ico_config_save();
        fprintf(stderr, "thor: graphics driver %s chosen\n", folder);
    }
    if ((f = fopen(mark, "w")) != NULL) {
        fprintf(f, "%s\n", folder);
        fclose(f);
    }
}
