package io.github.sirtobygirl.ico;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.ApplicationExitInfo;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Build;
import android.util.Log;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * How the game last ended. A crash is written down on the device, with the start and the end of the game's log. The next start asks
 * once whether it may be sent; "See what's sent" shows all of it. Nothing goes without a yes, and no save ever does. The settings
 * page can share the last report by hand too.
 */
final class ThorCrash {
    private static final String GRAPHICS = "the graphics driver stopped responding";
    private static final int LOG_HEAD = 16 * 1024, LOG_TAIL = 96 * 1024;
    private final Activity activity;
    private final SharedPreferences prefs;
    private final File report, facts;

    /** Before the game starts, which begins its log anew. */
    ThorCrash(Activity activity, SharedPreferences prefs, File files) {
        this.activity = activity;
        this.prefs = prefs;
        report = new File(activity.getFilesDir(), "thor-crash.txt");
        facts = new File(activity.getFilesDir(), "thor-crash.json"); // there while the report waits for an answer
        // The build that crashed is the one that ran last, not one installed since.
        int now = ThorConfig.build(activity), crashed = prefs.getInt("last-build", now);
        if (now != crashed || !prefs.contains("last-build")) prefs.edit().putInt("last-build", now).apply();
        try {
            // Left by the game when the graphics driver stopped: it then closes by itself, which is no crash to Android.
            boolean graphics = new File(files, ThorConfig.STOPPED).delete();
            ApplicationExitInfo end = Build.VERSION.SDK_INT < 30 ? null : last(); // Android does not say before 11
            if (end != null && end.getTimestamp() <= prefs.getLong("last-end", 0)) end = null;
            if (end != null) prefs.edit().putLong("last-end", end.getTimestamp()).apply();
            String reason = graphics ? GRAPHICS : end == null ? null : reason(end);
            if (reason == null) return;
            long when = end == null ? new File(files, ThorConfig.LOG).lastModified() : end.getTimestamp();
            String text = ThorConfig.NAME + " crash report\n" + "build: " + crashed + "\n" + Build.MANUFACTURER + " "
                    + Build.MODEL + ", Android " + Build.VERSION.RELEASE + "\n"
                    + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(when)) + "\n" + reason
                    + (end == null ? "" : ", status " + end.getStatus() + ": " + end.getDescription() + "\nmemory " + end.getPss() / 1024 + " MB")
                    + "\n\n--- the game's log ---\n"
                    + log(new File(files, ThorConfig.LOG), files);
            Files.write(report.toPath(), text.getBytes(StandardCharsets.UTF_8));
            if (graphics || sent(end)) Files.write(facts.toPath(), facts(end, crashed, graphics).toString(2).getBytes(StandardCharsets.UTF_8));
            Log.i(ThorConfig.TAG, "the game ended: " + reason);
        } catch (IOException | JSONException | RuntimeException error) {
            Log.w(ThorConfig.TAG, "crash report", error);
        }
    }

    /** The newest end of the game itself, not of a helper process. */
    private ApplicationExitInfo last() {
        List<ApplicationExitInfo> ends = activity.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(null, 0, 8);
        for (ApplicationExitInfo end : ends) if (activity.getPackageName().equals(end.getProcessName())) return end;
        return null;
    }

    private static String reason(ApplicationExitInfo end) {
        return switch (end.getReason()) {
            case ApplicationExitInfo.REASON_CRASH -> "crash (Java)";
            case ApplicationExitInfo.REASON_CRASH_NATIVE -> "crash (native)";
            case ApplicationExitInfo.REASON_ANR -> "stopped answering";
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "did not start";
            case ApplicationExitInfo.REASON_SIGNALED -> end.getStatus() != 9 || playing(end) ? "ended by signal " + end.getStatus() : null;
            case ApplicationExitInfo.REASON_LOW_MEMORY -> playing(end) ? "out of memory" : null; // behind other apps it is only Android making room
            case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> playing(end) ? "used too much" : null;
            case ApplicationExitInfo.REASON_EXIT_SELF -> end.getStatus() == 0 ? null : "ended with an error";
            default -> null;
        };
    }

    private static boolean playing(ApplicationExitInfo end) { return end.getImportance() <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE; }

    /** Whether the player is asked about it. An error the game ended itself for was on the screen already, such as a disc it can't read. */
    private static boolean sent(ApplicationExitInfo end) { return end.getReason() != ApplicationExitInfo.REASON_EXIT_SELF; }

    /** What the collector sorts reports by; the names are Android's. */
    private static JSONObject facts(ApplicationExitInfo end, int build, boolean graphics) throws JSONException {
        JSONObject out = new JSONObject();
        out.put("app", ThorConfig.REPORT_APP);
        out.put("build", build);
        boolean named = Build.MODEL.toLowerCase(Locale.ROOT).startsWith(Build.MANUFACTURER.toLowerCase(Locale.ROOT));
        out.put("device", cut(named ? Build.MODEL : Build.MANUFACTURER + " " + Build.MODEL, 80));
        out.put("android", cut(Build.VERSION.RELEASE, 40));
        if (end != null) {
            out.put("exit_status", end.getStatus());
            out.put("exit_time", end.getTimestamp());
            out.put("exit_rss_kb", Math.max(0, end.getRss()));
        }
        if (graphics) return out.put("exit_reason", "OTHER").put("exit_description", GRAPHICS);
        out.put("exit_reason", switch (end.getReason()) {
            case ApplicationExitInfo.REASON_CRASH -> "CRASH";
            case ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE";
            case ApplicationExitInfo.REASON_ANR -> "ANR";
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE";
            case ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED";
            case ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY";
            case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE";
            default -> "OTHER";
        });
        if (end.getDescription() != null) out.put("exit_description", cut(end.getDescription(), 300));
        return out;
    }

    private static String cut(String text, int longest) {
        String clean = text.replaceAll("\\p{Cntrl}", " ");
        return clean.length() <= longest ? clean : clean.substring(0, longest);
    }

    /** The log's start, which names the graphics driver, and its end. */
    private static String log(File log, File files) throws IOException {
        if (!log.isFile()) return "(none)";
        try (RandomAccessFile file = new RandomAccessFile(log, "r")) {
            long size = file.length();
            String text = size <= LOG_HEAD + LOG_TAIL ? part(file, 0, size) : part(file, 0, LOG_HEAD) + "\n... (cut)\n" + part(file, size - LOG_TAIL, LOG_TAIL);
            return clean(text, files.getAbsolutePath());
        }
    }

    private static String part(RandomAccessFile file, long from, long length) throws IOException {
        byte[] bytes = new byte[(int) length];
        file.seek(from);
        file.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    /** Folders of the device become names: a memory card's id, or a folder the player made, is not ours to send. */
    static String clean(String text, String files) {
        return text.replace(files, "<files>").replaceAll("(?:/storage/|/sdcard|/mnt/|content://)[^\\s\"',;)]*", "<path>").replace('\0', ' ');
    }

    // ---- the question at the next start

    /** Asks about a crash that waits for an answer, then goes on with next; straight on when there is none. */
    void ask(Runnable next) {
        if (ThorConfig.reports(activity).isEmpty() || !facts.isFile() || !report.isFile()) {
            next.run();
            return;
        }
        if (prefs.getBoolean("crash-always", false)) {
            send(next);
            return;
        }
        AlertDialog dialog = ThorGate.dialog(activity, ThorConfig.GAME_NAME + " closed unexpectedly last time",
                        "Send a crash report to help fix it?\n\nIt has the crash details, the game's log, and your device's model and Android version. "
                                + "It does not have your name, email, accounts, saves, photos, or anything from other apps.")
                .setPositiveButton("Send", (d, w) -> send(next))
                .setNegativeButton("Don't send", (d, w) -> {
                    facts.delete();
                    next.run();
                })
                .setNeutralButton("See what's sent", null)
                .create();
        ThorGate.show(activity, dialog);
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> look()); // set here so that looking does not close the question
    }

    private void look() {
        TextView text = new TextView(activity);
        text.setTypeface(Typeface.MONOSPACE);
        text.setTextSize(11);
        int side = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        text.setPadding(side, 0, side, 0);
        try {
            text.setText(read(facts) + "\n\n" + read(report));
        } catch (IOException gone) {
            text.setText("The report can't be read.");
        }
        ScrollView all = new ScrollView(activity);
        all.addView(text);
        ThorGate.show(activity, ThorGate.dialog(activity, "Everything in this report", null).setView(all).setPositiveButton("Back", null).setCancelable(true).create());
    }

    private void send(Runnable next) {
        AlertDialog wait = ThorGate.dialog(activity, "Sending the crash report…", "This takes a few seconds.").create();
        ThorGate.show(activity, wait);
        Thread thread = new Thread(() -> {
            String code = null, problem = "The report server could not be reached.";
            try {
                code = post(ThorConfig.reports(activity), pack(Files.readAllBytes(facts.toPath()), Files.readAllBytes(report.toPath())));
            } catch (Refused no) {
                problem = no.getMessage();
            } catch (IOException | JSONException | RuntimeException error) {
                Log.w(ThorConfig.TAG, "crash report: not sent", error);
            }
            String sent = code, why = problem;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                wait.dismiss();
                if (sent != null) sent(sent, next); else failed(why, next);
            });
        }, "crash-report");
        thread.setDaemon(true);
        thread.start();
    }

    private void sent(String code, Runnable next) {
        facts.delete();
        Log.i(ThorConfig.TAG, "crash report: sent as " + code);
        boolean always = prefs.getBoolean("crash-always", false);
        ThorGate.show(activity, ThorGate.dialog(activity, "Report sent. Thank you!", "Your report's code is " + code
                        + ".\nMention it if you write about this crash, so it can be found.")
                .setPositiveButton("Play", (d, w) -> next.run())
                .setNeutralButton(always ? "Stop sending automatically" : "Always send after a crash", (d, w) -> {
                    prefs.edit().putBoolean("crash-always", !always).apply();
                    next.run();
                }).create());
    }

    private void failed(String why, Runnable next) {
        ThorGate.show(activity, ThorGate.dialog(activity, "The report was not sent", why)
                .setPositiveButton("Try again", (d, w) -> send(next))
                .setNegativeButton("Play", (d, w) -> {
                    facts.delete(); // asked once; the settings page can still share it
                    next.run();
                }).create());
    }

    /** The collector answered, but did not take the report. */
    private static final class Refused extends IOException {
        Refused(String why) { super(why); }
    }

    static byte[] pack(byte[] facts, byte[] report) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("meta.json"));
            zip.write(facts);
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("report.txt"));
            zip.write(report);
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    private static String post(String server, byte[] body) throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) new URL(server + "/v1/crash").openConnection();
        try {
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(30000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/zip");
            connection.setRequestProperty("User-Agent", ThorConfig.REPORT_APP);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body);
            }
            int status = connection.getResponseCode();
            if (status == 429) throw new Refused("Too many reports were sent. Try again in an hour.");
            if (status != 201) throw new Refused("The report server did not accept it (error " + status + ").");
            try (InputStream in = connection.getInputStream()) {
                byte[] answer = new byte[2048];
                String code = new JSONObject(new String(answer, 0, in.readNBytes(answer, 0, answer.length), StandardCharsets.UTF_8)).getString("code");
                if (!code.matches("[0-9A-Z]{4,12}")) throw new IOException("a strange answer");
                return code;
            }
        } finally {
            connection.disconnect();
        }
    }

    private static String read(File file) throws IOException { return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8); }

    // ---- by hand, from the settings page

    /** Of when the kept report is, or null without one. */
    String when() {
        return report.isFile() ? new SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(new Date(report.lastModified())) : null;
    }

    void share() {
        if (!report.isFile()) return;
        try {
            Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, ThorConfig.NAME + " crash report")
                    .putExtra(Intent.EXTRA_TEXT, read(report));
            activity.startActivity(Intent.createChooser(send, "Share the report"));
        } catch (IOException | RuntimeException error) {
            Log.w(ThorConfig.TAG, "crash report", error);
        }
    }
}
