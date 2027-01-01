package io.github.sirtobygirl.ico;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.util.Log;
import com.defnf.icopc.BuildConfig;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Pattern;

/** What is this game's own on the Java side; the classes beside it that read this are Thor-Template's, unchanged. */
final class ThorConfig {
    static final String NAME = "ICO Dual Screen";
    /** The foot of the settings page: who made what this is built on. */
    static final String CREDIT = "built on ico-pc by nathanialf and the ico decompilation contributors";
    /** Where the releases are, for the updater. Tags are thor-build-N, N being the versionCode. */
    static final String REPO = "SirTobyGirl/ICO-Dual-Screen";
    /** The repository is there for players. Until then nothing is asked of it: no updates, no feedback form. */
    static final boolean RELEASED = true;
    /** For the notices before the game (ThorGate): the game's name alone, what this is built on, whose the game is, and where to say thanks. */
    static final String GAME_NAME = "ICO", BUILT_ON = "nathanialf's ico-pc", NOT_FROM = "Not from Sony.", KOFI = "https://ko-fi.com/sirtobycreations";
    /** Upstream's activity, which ThorGate starts; AndroidManifest.xml here names it too. */
    static final String GAME = "com.defnf.icopc.IcoActivity";
    /** The app's name for the crash collector, which has to know it (PORTS in its collector.py). */
    static final String REPORT_APP = "ico-thor";
    static final String TAG = "IcoThor"; // for adb logcat

    /** The modes the game offers, a bit each, and the one a new player starts in (docs/THOR_PORT.md, "Modes"). */
    static final int MODES = 1 << ThorFamily.PERFORMANCE;
    static final int MODE = ThorFamily.PERFORMANCE;

    /** The folder of saves inside the app's files folder, and the names in it that are saves. */
    static final String SAVE_FOLDER = "memcard";
    static final Pattern SAVES = Pattern.compile("B[A-Z]{5}-\\d{5}\\w*");
    /** The game's log inside the app's files folder; its end goes into a crash report. */
    static final String LOG = "logs/ico-pc.log";
    /** What the game leaves there when the graphics driver stopped (thor_graphics_stopped in thor.h). */
    static final String STOPPED = "logs/thor-graphics-stopped";

    private ThorConfig() {}

    static boolean debug(Context context) { return (context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0; }


    static String version(Context context) { return BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")"; }

    static int build(Context context) { return BuildConfig.VERSION_CODE; }

    /** Where crash reports go, https://, from the build; empty in a build without one, which then never asks. For tests a debug build takes it from files/thor-reports. */
    static String reports(Context context) { return test(context, "thor-reports", BuildConfig.THOR_REPORTS); }

    /** The online server, wss://; empty in a build without one, which then has nothing online. For tests a debug build takes it from files/thor-server. */
    static String server(Context context) { return test(context, "thor-server", BuildConfig.THOR_SERVER); }

    private static String test(Context context, String name, String built) {
        File test = new File(context.getExternalFilesDir(null), name);
        if (debug(context) && test.exists()) try {
            return new String(Files.readAllBytes(test.toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException unreadable) {
            Log.w(TAG, name, unreadable);
        }
        return built;
    }
}
