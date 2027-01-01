package io.github.sirtobygirl.ico;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Watches the graphics memory of this process. With our driver it stays under 1 GB; with the Adreno 740's own every pipeline keeps about
 * 24 MB, until Android ends apps or the handheld hangs. So the player is told in time, and the game closes before the rest of it suffers.
 */
final class ThorMemory {
    private static final long EVERY_MS = 2000, WARN = 2L << 30;

    private final Activity activity;
    private final File used = new File("/sys/class/kgsl/kgsl/proc/" + Process.myPid() + "/kernel");
    private final long most;
    private long next;
    private boolean warned, over;
    private AlertDialog dialog;

    ThorMemory(Activity activity) {
        this.activity = activity;
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        activity.getSystemService(ActivityManager.class).getMemoryInfo(info);
        most = most(info.totalMem);
    }

    /** The graphics memory at which the game closes: under half of the handheld's, 3.1 GB of the smallest Thor's 7. */
    static long most(long total) { return Math.max(WARN + (WARN >> 2), total / 100 * 45); }

    /** From the look at the game, on the main thread. */
    void look() {
        long now = SystemClock.uptimeMillis();
        if (over || now < next) return;
        next = now + EVERY_MS;
        long bytes;
        try {
            bytes = Long.parseLong(new String(Files.readAllBytes(used.toPath()), StandardCharsets.US_ASCII).trim());
        } catch (IOException | NumberFormatException | SecurityException notHere) {
            over = true; // another kernel: nothing to watch
            return;
        }
        if (bytes >= most) {
            over = true;
            Log.w(ThorConfig.TAG, "graphics memory " + (bytes >> 20) + " MB: the game has to close");
            new File(activity.getFilesDir(), "thor-turnip.tries").delete(); // thor_driver.c: our driver gets another go
            say("Out of memory", "The game has to close now, or your handheld may freeze.\n\nStart it again to go on from your last save.", false);
        } else if (bytes >= WARN && !warned) {
            warned = true;
            Log.w(ThorConfig.TAG, "graphics memory " + (bytes >> 20) + " MB of " + (most >> 20));
            say("Memory is running low", "The game is using too much memory and will have to close soon.\n\nPlease save, then close the game and start it again.", true);
        }
    }

    private void say(String title, String message, boolean goOn) {
        if (dialog != null) dialog.dismiss();
        AlertDialog.Builder box = ThorGate.dialog(activity, title, message);
        if (goOn) box.setPositiveButton("Keep playing", null).setNegativeButton("Close the game", (d, w) -> close());
        else box.setPositiveButton("Close the game", (d, w) -> close());
        dialog = box.create();
        ThorGate.show(activity, dialog);
    }

    private void close() {
        activity.finishAndRemoveTask();
        new Handler(Looper.getMainLooper()).postDelayed(() -> System.exit(0), 3000); // its memory goes only with the process
    }

    void gone() {
        if (dialog != null) dialog.dismiss();
        dialog = null;
    }
}
