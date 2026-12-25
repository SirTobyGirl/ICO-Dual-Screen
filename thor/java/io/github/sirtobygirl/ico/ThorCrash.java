package io.github.sirtobygirl.ico;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;
import com.defnf.icopc.BuildConfig;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * How the game last ended. A crash is written down on the device, with the end of the game's log, and only leaves it by the
 * player's own share. Upstream's own report page is in its test builds alone.
 */
final class ThorCrash {
    private static final int LOG_TAIL = 24 * 1024;
    private final Activity activity;
    private final File report;

    /** Before the game starts, which begins its log anew. */
    ThorCrash(Activity activity, SharedPreferences prefs, File files) {
        this.activity = activity;
        report = new File(activity.getFilesDir(), "thor-crash.txt");
        if (Build.VERSION.SDK_INT < 30) return; // Android does not say before 11
        try {
            ActivityManager manager = activity.getSystemService(ActivityManager.class);
            List<ApplicationExitInfo> ends = manager.getHistoricalProcessExitReasons(null, 0, 1);
            if (ends.isEmpty() || ends.get(0).getTimestamp() <= prefs.getLong("last-end", 0)) return;
            ApplicationExitInfo end = ends.get(0);
            prefs.edit().putLong("last-end", end.getTimestamp()).apply();
            String reason = reason(end);
            if (reason == null) return;
            String text = "ICO Dual Screen " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")\n" + Build.MANUFACTURER + " "
                    + Build.MODEL + ", Android " + Build.VERSION.RELEASE + "\n"
                    + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(end.getTimestamp())) + "\n" + reason + ", status "
                    + end.getStatus() + ": " + end.getDescription() + "\nmemory " + end.getPss() / 1024 + " MB\n\n--- end of the game's log ---\n"
                    + tail(new File(files, "logs/ico-pc.log"));
            Files.write(report.toPath(), text.getBytes(StandardCharsets.UTF_8));
            Log.i("IcoThor", "the game ended: " + reason);
        } catch (IOException | RuntimeException error) {
            Log.w("IcoThor", "crash report", error);
        }
    }

    private static String reason(ApplicationExitInfo end) {
        return switch (end.getReason()) {
            case ApplicationExitInfo.REASON_CRASH -> "crash (Java)";
            case ApplicationExitInfo.REASON_CRASH_NATIVE -> "crash (native)";
            case ApplicationExitInfo.REASON_ANR -> "stopped answering";
            case ApplicationExitInfo.REASON_LOW_MEMORY -> "out of memory";
            case ApplicationExitInfo.REASON_EXIT_SELF -> end.getStatus() == 0 ? null : "ended with an error";
            default -> null;
        };
    }

    private static String tail(File log) throws IOException {
        if (!log.isFile()) return "(none)";
        try (RandomAccessFile file = new RandomAccessFile(log, "r")) {
            long start = Math.max(0, file.length() - LOG_TAIL);
            byte[] bytes = new byte[(int) (file.length() - start)];
            file.seek(start);
            file.readFully(bytes);
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    /** Of when the kept report is, or null without one. */
    String when() {
        return report.isFile() ? new SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(new Date(report.lastModified())) : null;
    }

    void share() {
        if (!report.isFile()) return;
        try {
            Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "ICO Dual Screen crash report")
                    .putExtra(Intent.EXTRA_TEXT, new String(Files.readAllBytes(report.toPath()), StandardCharsets.UTF_8));
            activity.startActivity(Intent.createChooser(send, "Share the report"));
        } catch (IOException | RuntimeException error) {
            Log.w("IcoThor", "crash report", error);
        }
    }
}
