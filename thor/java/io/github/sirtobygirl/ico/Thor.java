package io.github.sirtobygirl.ico;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Surface;
import android.view.View;
import com.defnf.icopc.BuildConfig;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Joins upstream's activity to the lower screen: one call from its onCreate, the rest follows the activity's own life. */
public final class Thor implements Application.ActivityLifecycleCallbacks, ThorSecondScreen.Panel, ThorPanelView.Game {
    private static final String TAG = "IcoThor";
    private static final long LOOK_MS = 33, SAVE_MS = 20000;
    private static final float[] FOG = {1, 1.5f, 2, 3, 4};

    private static Thor running;

    private final Activity activity;
    private final File files;
    private final SharedPreferences prefs;
    private final ThorSecondScreen screen;
    private final ThorMap map;
    private final ThorLights lights;
    private final ThorSaveSync saves;
    private final String server;
    private final ThorTogether together;
    private final ThorGhosts ghosts;
    private final ThorCrash crash;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable look = this::look;
    private final float[] values = new float[ThorState.VALUES];
    private final List<ThorPanelView.Setting> settings = new ArrayList<>();
    private String[] gameSettings = {};
    private ThorPanelView panel;
    private ThorLowerView lower;
    private DemoView demo; // while the game is not there yet
    private ThorFit fit;
    private int lowerWidth, lowerHeight;
    private boolean pictureOn;
    private ThorState state;
    private boolean resumed, bridge = true;
    private int held, dumped;
    private long slowest, logged, saved, waiting;

    /** From IcoActivity.onCreate. */
    public static void begin(Activity activity) {
        running = new Thor(activity);
        activity.getApplication().registerActivityLifecycleCallbacks(running);
    }

    /** From IcoActivity.onActivityResult: true when the answer was for us. */
    public static boolean result(int request, int result, Intent data) {
        return running != null && running.saves.onResult(request, result, data);
    }

    private Thor(Activity activity) {
        this.activity = activity;
        files = activity.getExternalFilesDir(null);
        prefs = activity.getSharedPreferences("thor-settings", Context.MODE_PRIVATE);
        crash = new ThorCrash(activity, prefs, files);
        ThorDriver.unpack(activity, prefs);
        map = new ThorMap(activity.getFilesDir(), () -> { if (panel != null) panel.invalidate(); });
        lights = new ThorLights(activity.getApplicationContext(), activity.getFilesDir());
        saves = new ThorSaveSync(activity, files);
        server = server(files);
        together = server.isEmpty() ? null : new ThorTogether();
        ghosts = new ThorGhosts(prefs);
        screen = new ThorSecondScreen(activity, this);
        saves.syncAsync(); // the game reads its card only when the player loads
        if (!BuildConfig.DEBUG) new ThorUpdater(activity, activity.getFilesDir(), () -> state == null || !state.playing).start();
    }

    /** Ours, wss://; empty in a build without one. For tests a debug build takes it from files/thor-server. */
    private static String server(File files) {
        File test = new File(files, "thor-server");
        if (BuildConfig.DEBUG && test.exists()) try {
            return new String(Files.readAllBytes(test.toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException unreadable) {
            Log.w(TAG, "thor-server", unreadable);
        }
        return BuildConfig.THOR_SERVER;
    }

    // ---- the look at the game, thirty times a second

    private void look() {
        if (!resumed) return;
        handler.postDelayed(look, LOOK_MS);
        if (!bridge) return;
        long begin = System.nanoTime();
        String room;
        try {
            ThorNative.state(values);
            room = ThorNative.room();
        } catch (UnsatisfiedLinkError notOurs) {
            Log.w(TAG, "the game tells the lower screen nothing");
            bridge = false;
            return;
        }
        if (state == null) {
            ThorNative.buttonCaps(ThorButtons.get(prefs));
            ThorNative.fogDistance(FOG[fog()]);
        }
        state = new ThorState(values);
        demo();
        if (state.playing) map.follow(state, room);
        if (!server.isEmpty()) ghosts.show(state, together.on());
        if (panel != null) panel.show(state, room);
        if (lower != null) {
            boolean outside = state.title || state.scene || state.paused || state.gameOver;
            lower.show(state.movie ? ThorLowerView.BLACK
                    : outside || state.playing && prefs.getBoolean("hide-panel", false) ? ThorLowerView.EXTENDED : ThorLowerView.PANEL);
            area();
        }
        if (prefs.getBoolean("lights", true)) lights.show(state);
        slowest = Math.max(slowest, System.nanoTime() - begin);
        long now = System.currentTimeMillis();
        if (now - saved > SAVE_MS) {
            saved = now;
            map.save();
        }
        if (!BuildConfig.DEBUG) return;
        if (now - logged > 5000) {
            logged = now;
            Log.i(TAG, room + " playing=" + state.playing + " at " + state.x + "," + state.y + "," + state.z + " girl=" + state.girl + " "
                    + state.girlX + "," + state.girlY + "," + state.girlZ + " weapon=" + state.weapon + " s=" + state.seconds + " plan="
                    + state.plan + " light=" + Integer.toHexString(state.light) + " shadows=" + state.shadows + " paused=" + state.paused
                    + " scene=" + state.scene + " title=" + state.title + " movie=" + state.movie + " save=" + state.canSaveState
                    + " look_us=" + slowest / 1000 + " ghosts=" + ghosts);
            slowest = 0;
        }
        if (state.playing && state.plan != dumped) dump(state, room);
    }

    /** Something to play while upstream's start reads the disc in, which can take minutes the first time. */
    private void demo() {
        boolean there = state.tick != 0 || state.playing || state.title || state.movie;
        long now = System.currentTimeMillis();
        if (waiting == 0) waiting = now;
        if (there && demo != null) {
            demo.done();
            lower.removeView(demo);
            demo = null;
        } else if (!there && demo == null && lower != null && now - waiting > 3000 && ThorButtons.asked(prefs)) {
            demo = new DemoView(lower.getContext(), prefs);
            lower.lay(demo);
        }
    }

    /** Tells the game which part of the picture the lower screen shows, and only while it can be seen. */
    private void area() {
        boolean on = lower != null && lower.pictureUp() && lowerWidth > 0;
        if (on == pictureOn) return;
        pictureOn = on;
        View top = activity.getWindow().getDecorView();
        float across = top.getWidth(), tall = top.getHeight();
        if (!on || across == 0 || tall == 0) {
            ThorNative.lowerArea(0, 0, 0, 0);
            return;
        }
        // the fit is in parts of the top screen's width; heights are wanted in parts of its height
        float shape = across / tall;
        ThorNative.lowerArea(1 + fit.gap * shape, fit.width, fit.width * lowerHeight / lowerWidth * shape, fit.side);
    }

    private void surface(Surface surface, int width, int height) {
        lowerWidth = surface != null ? width : 0;
        lowerHeight = height;
        pictureOn = false;
        try {
            if (surface == null) ThorNative.lowerArea(0, 0, 0, 0);
            ThorNative.lowerSurface(surface);
        } catch (UnsatisfiedLinkError early) {
            Log.w(TAG, "the game is not there yet for the lower screen's picture");
        }
    }

    /** Development: files/thor-dump has the plan, the marks and the kinds written out for thor/tools. */
    private void dump(ThorState state, String room) {
        dumped = state.plan;
        if (!new File(files, "thor-dump").delete()) return;
        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(new File(files, "thor-dump.bin")))) {
            for (float[] part : new float[][] {values, ThorNative.marks(), ThorNative.plan(), ThorNative.place(state.stage)}) {
                out.writeInt(part == null ? 0 : part.length);
                if (part != null) for (float value : part) out.writeFloat(value);
            }
            for (String words : new String[] {room, ThorNative.kinds(), ThorNative.settings()}) out.writeUTF(words);
            Log.i(TAG, "dumped");
        } catch (IOException failed) {
            Log.w(TAG, "dump", failed);
        }
    }

    // ---- ThorPanelView.Game

    @Override public void button(int bits, boolean down) {
        held = down ? held | bits : held & ~bits;
        if (bridge) ThorNative.buttons(held);
    }

    @Override public String states() { return bridge ? ThorNative.states() : ""; }
    @Override public void saveState(int slot) { ThorNative.ask(ThorNative.STATE_SAVE, slot, 0); }
    @Override public void loadState(int slot) { ThorNative.ask(ThorNative.STATE_LOAD, slot, 0); }
    @Override public float[] marks() { return ThorNative.marks(); }
    @Override public ThorMap map() { return map; }
    @Override public ThorTogether together() { return together; }
    @Override public String server() { return server; }
    @Override public ThorGhosts ghosts() { return ghosts; }

    @Override public String about() {
        return "ICO Dual Screen " + BuildConfig.VERSION_NAME + "  \u00b7  built on ico-pc by nathanialf and the ico decompilation contributors";
    }

    @Override public List<ThorPanelView.Setting> settings() {
        gameSettings = bridge ? ThorNative.settings().split("\n") : new String[0];
        if (settings.isEmpty() && gameSettings.length > 1) {
            own("Hide panel in play", "hide-panel", false, on -> {});
            settings.add(new ThorPanelView.Setting() {
                @Override public String name() { return "Fog distance"; }
                @Override public String value() { return fog() == 0 ? "Original" : (FOG[fog()] + " times").replace(".0", ""); }
                @Override public void step(int direction) {
                    prefs.edit().putInt("fog", (fog() + direction + FOG.length) % FOG.length).apply();
                    ThorNative.fogDistance(FOG[fog()]);
                }
            });
            settings.add(new ThorPanelView.Setting() {
                @Override public String name() { return "Button prompts"; }
                @Override public String value() { return ThorButtons.WORDS[ThorButtons.get(prefs)]; }
                @Override public void step(int direction) {
                    int kinds = ThorButtons.WORDS.length;
                    caps((ThorButtons.get(prefs) + direction + kinds) % kinds);
                }
            });
            settings.add(new ThorPanelView.Setting() {
                @Override public String name() { return "Line up the two screens"; }
                @Override public String value() { return "Start"; }
                @Override public void step(int direction) { activity.startActivity(new Intent(activity, AlignActivity.class)); }
                @Override public boolean action() { return true; }
            });
            // Off until the player says so: it tells the server where they walk, and shows it to others.
            if (!server.isEmpty()) own("Others as ghosts", "ghosts", false, on -> haunt());
            own("Stick lights", "lights", true, on -> {
                if (on) lights.start(); else lights.stop();
            });
            settings.add(new ThorPanelView.Setting() {
                @Override public String name() { return "Save folder"; }
                @Override public String value() { return saves.enabled() ? saves.status() : "Choose a folder"; }
                @Override public void step(int direction) { if (saves.enabled()) saves.syncAsync(); else saves.pick(); }
                @Override public boolean action() { return true; }
            });
            settings.add(new ThorPanelView.Setting() {
                @Override public String name() { return "Stop using the save folder"; }
                @Override public String value() { return saves.enabled() ? "Stop" : "\u2013"; }
                @Override public void step(int direction) { saves.clear(); }
                @Override public boolean action() { return true; }
            });
            settings.add(new ThorPanelView.Setting() {
                @Override public String name() { return "Share the last crash report"; }
                @Override public String value() { return crash.when() == null ? "None" : "From " + crash.when(); }
                @Override public void step(int direction) { crash.share(); }
                @Override public boolean action() { return true; }
            });
            for (int i = 0; i < gameSettings.length; i++) game(i);
        }
        return settings;
    }

    private void haunt() {
        if (resumed && !server.isEmpty() && prefs.getBoolean("ghosts", false)) ghosts.start(server);
        else ghosts.stop();
    }

    private int fog() { return Math.max(0, Math.min(FOG.length - 1, prefs.getInt("fog", 0))); }

    private void caps(int kind) {
        ThorButtons.set(prefs, kind);
        ThorNative.buttonCaps(kind);
    }

    /** One of upstream's own settings, changed as its menu does it. */
    private void game(int at) {
        settings.add(new ThorPanelView.Setting() {
            private String part(int which) {
                String[] parts = at < gameSettings.length ? gameSettings[at].split("\t", -1) : new String[0];
                return which < parts.length ? parts[which] : "";
            }
            @Override public String name() { return part(0); }
            @Override public String value() { return part(1); }
            @Override public void step(int direction) { ThorNative.ask(ThorNative.SETTING, at, direction); }
        });
    }

    private void own(String name, String key, boolean initial, Consumer<Boolean> apply) {
        settings.add(new ThorPanelView.Setting() {
            @Override public String name() { return name; }
            @Override public String value() { return prefs.getBoolean(key, initial) ? "On" : "Off"; }
            @Override public void step(int direction) {
                boolean on = !prefs.getBoolean(key, initial);
                prefs.edit().putBoolean(key, on).apply();
                apply.accept(on);
            }
        });
    }

    // ---- ThorSecondScreen.Panel

    @Override public View create(Context context) {
        fit = ThorFit.load(activity);
        panel = new ThorPanelView(context, this);
        lower = new ThorLowerView(context, panel, panel::busy, this::surface);
        if (!ThorButtons.asked(prefs)) {
            View[] question = {null};
            question[0] = ThorButtons.question(context, kind -> {
                caps(kind);
                if (lower != null) lower.removeView(question[0]);
            });
            lower.lay(question[0]);
        }
        return lower;
    }

    @Override public void gone() {
        if (panel != null) panel.release();
        panel = null;
        lower = null;
        demo = null;
    }

    // ---- the activity's life

    @Override public void onActivityResumed(Activity which) {
        if (which != activity || resumed) return;
        resumed = true;
        screen.start();
        saves.startPolling();
        if (prefs.getBoolean("lights", true)) lights.start();
        haunt();
        handler.post(look);
    }

    @Override public void onActivityPaused(Activity which) {
        if (which != activity || !resumed) return;
        resumed = false;
        handler.removeCallbacks(look);
        screen.stop();
        button(~0, false);
        saves.stopPolling();
        haunt();
        lights.stop();
        map.save();
    }

    @Override public void onActivityDestroyed(Activity which) {
        if (which != activity) return;
        activity.getApplication().unregisterActivityLifecycleCallbacks(this);
        lights.close();
        if (together != null) together.leave();
        if (running == this) running = null;
    }

    @Override public void onActivityCreated(Activity which, Bundle state) {}
    @Override public void onActivityStarted(Activity which) {}
    @Override public void onActivityStopped(Activity which) {}
    @Override public void onActivitySaveInstanceState(Activity which, Bundle state) {}
}
