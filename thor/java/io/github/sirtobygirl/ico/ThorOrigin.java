package io.github.sirtobygirl.ico;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;
import java.util.Arrays;
import java.util.List;

/**
 * The game is given out on its own GitHub page only. Android names the app that installed this one: when that was a catalogue or a
 * store, the game does not start, and a notice says who made it and where to get it. Installing the APK from GitHub over the top puts
 * it right and keeps the saves, which uninstalling would delete, so the notice says that too. An APK opened from a browser or a file
 * manager goes through Android's own installer, and is never held up; nor is one put in over adb, or this app's own update.
 * It holds for every update too: a catalogue also offers its updates to players who came from GitHub. Nothing is sent anywhere.
 */
final class ThorOrigin {
    /** Android's own hand in an install, and Obtainium, which takes the APK from the GitHub page the player gave it. */
    private static final List<String> PLAIN = Arrays.asList("com.android.shell", "com.android.documentsui", "com.google.android.documentsui",
            "dev.imranr.obtainium", "dev.imranr.obtainium.fdroid");

    private ThorOrigin() {}

    /** Whether an install by that app is one of our own page's. */
    static boolean ours(String from, String self) {
        // Every maker's own installer has a name of this kind (com.google.android.packageinstaller, com.miui.packageinstaller).
        return from == null || from.equals(self) || from.endsWith(".packageinstaller") || PLAIN.contains(from);
    }

    /** Goes on with next, unless another app installed this one. */
    static void check(Activity activity, Runnable next) {
        PackageManager packages = activity.getPackageManager();
        String from = null;
        try {
            from = Build.VERSION.SDK_INT >= 30 ? packages.getInstallSourceInfo(activity.getPackageName()).getInstallingPackageName()
                    : packages.getInstallerPackageName(activity.getPackageName());
        } catch (PackageManager.NameNotFoundException never) {
            Log.w(ThorConfig.TAG, "origin", never);
        }
        Log.i(ThorConfig.TAG, "origin: installed by " + from);
        if (ours(from, activity.getPackageName())) {
            next.run();
            return;
        }
        String app = name(packages, from);
        // About twelve lines show on the Thor before it scrolls: the warning about the saves has to be among them.
        AlertDialog dialog = ThorGate.dialog(activity, "Please get this from SirTobyGirl's GitHub",
                        "This came through " + app + ". SirTobyGirl made it, on top of " + ThorConfig.BUILT_ON + ", and it only runs from its page.\n\n"
                                + "Press Get it from GitHub and install that APK over this one. DO NOT UNINSTALL FIRST: that deletes your saves. "
                                + "After that, update from inside the game: an update through " + app + " locks it again.\n\n"
                                + "WHY? Launchers can list a port without asking its maker. Players then don't see who made it, which device it is for "
                                + "or where to get help, and donations there can go to the launcher, not the maker.\n\n"
                                + "Free, made for the AYN Thor. " + ThorConfig.NOT_FROM)
                .setPositiveButton("Get it from GitHub", null)
                .setNegativeButton("Close", (d, w) -> activity.finish())
                .setNeutralButton("Support on Ko-fi", null)
                .create();
        ThorGate.show(activity, dialog);
        // Set here so that a look at either page does not close the notice.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> ThorGate.open(activity, "https://github.com/" + ThorConfig.REPO + "/releases/latest"));
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> ThorGate.open(activity, ThorConfig.KOFI));
    }

    private static String name(PackageManager packages, String from) {
        try {
            return packages.getApplicationLabel(packages.getApplicationInfo(from, 0)).toString();
        } catch (PackageManager.NameNotFoundException hidden) {
            return "another app"; // Android 11 and later name only the apps we may see
        }
    }
}
