package io.github.sirtobygirl.ico;

import android.app.Activity;
import android.app.Application;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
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
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Joins upstream's activity to the lower screen: one call from its onCreate, the rest follows the activity's own life. */
public final class Thor implements Application.ActivityLifecycleCallbacks, ThorSecondScreen.Panel, ThorPanelView.Game {
    private static final String TAG = ThorConfig.TAG;
    private static final long LOOK_MS = 33, SAVE_MS = 20000;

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
    private ThorPanelView panel;
    private ThorLowerView lower;
    private DemoView demo; // while the game is not there yet
    private ThorFit fit;
    private int lowerWidth, lowerHeight;
    private boolean pictureOn;
    private ThorState state;
    private boolean resumed, asking, bridge = true;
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
        server = ThorConfig.server(activity);
        together = server.isEmpty() ? null : new ThorTogether();
        ghosts = new ThorGhosts(prefs);
        screen = new ThorSecondScreen(activity, this);
        saves.syncAsync(); // the game reads its card only when the player loads
        if (ThorConfig.RELEASED && !BuildConfig.DEBUG) new ThorUpdater(activity, activity.getFilesDir(), () -> state == null || !state.playing).start();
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
            ThorNative.mode(mode());
        }
        state = new ThorState(values);
        demo();
        if (state.playing) map.follow(state, room);
        if (!server.isEmpty()) ghosts.show(state, together.on());
        if (panel != null) panel.show(state, room);
        if (lower != null) {
            lower.show(state.movie ? ThorLowerView.BLACK
                    : outside(state) || state.playing && prefs.getBoolean("hide-panel", false) ? ThorLowerView.EXTENDED : ThorLowerView.PANEL);
            area();
        }
        question();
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

    /** The only two questions, each asked once and never during play: which buttons the handheld has, and being online. */
    private void question() {
        if (asking || lower == null || demo != null || state != null && state.playing) return;
        boolean buttons = !ThorButtons.asked(prefs);
        if (!buttons && (server.isEmpty() || prefs.contains("ghosts"))) return;
        asking = true;
        ThorLowerView over = lower;
        View[] page = {null};
        Runnable done = () -> {
            over.removeView(page[0]);
            asking = false;
        };
        page[0] = buttons ? ThorButtons.question(over.getContext(), kind -> {
            caps(kind);
            done.run();
        }) : ThorButtons.online(over.getContext(), yes -> {
            prefs.edit().putBoolean("ghosts", yes).apply();
            haunt();
            done.run();
        });
        over.lay(page[0]);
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
        } else if (!there && demo == null && lower != null && now - waiting > 3000 && !asking) {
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
            for (String words : new String[] {room, ThorNative.kinds(), ""}) out.writeUTF(words);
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

    @Override public String about() { return ThorConfig.NAME + " " + ThorConfig.version(activity) + "  \u00b7  " + ThorConfig.CREDIT; }

    /** The game can carry its picture on under the panel. */
    @Override public boolean canHide() { return bridge && lowerWidth > 0 && state != null && (state.playing || outside(state)) && !state.movie; }

    // In play this is the setting "Hide panel in play"; elsewhere the picture is there already, under the panel.
    @Override public void hide() {
        hidePanel(true);
        if (lower != null) lower.hide();
    }

    @Override public void keep() {
        if (lower != null) lower.keep();
        hidePanel(false);
    }

    private void hidePanel(boolean on) {
        if (state != null && state.playing && !outside(state)) prefs.edit().putBoolean("hide-panel", on).apply();
    }

    private static boolean outside(ThorState state) { return state.title || state.scene || state.paused || state.gameOver; }

    /** Thor-Template's list (FAMILY.md); ThorFamily gives them their order and their line of help. */
    @Override public List<ThorPanelView.Setting> settings() {
        if (!settings.isEmpty()) return settings;
        settings.add(new ThorPanelView.Setting() {
            @Override public String name() { return ThorFamily.MODE; }
            @Override public String value() { return ThorFamily.MODES[mode()]; }
            @Override public void step(int direction) {
                prefs.edit().putInt("mode", ThorFamily.nextMode(mode(), direction, ThorConfig.MODES)).apply();
                if (bridge) ThorNative.mode(mode());
            }
            @Override public boolean there() { return Integer.bitCount(ThorConfig.MODES) > 1; }
        });
        settings.add(new ThorPanelView.Setting() {
            @Override public String name() { return ThorFamily.BUTTONS; }
            @Override public String value() { return ThorButtons.WORDS[ThorButtons.get(prefs)]; }
            @Override public void step(int direction) { caps(Math.floorMod(ThorButtons.get(prefs) + direction, ThorButtons.WORDS.length)); }
        });
        own(ThorFamily.LIGHTS, "lights", true, () -> true, on -> {
            if (on) lights.start(); else lights.stop();
        });
        own(ThorFamily.HIDE, "hide-panel", false, () -> true, on -> {});
        press(ThorFamily.ALIGN, () -> "Start", () -> true, () -> activity.startActivity(new Intent(activity, AlignActivity.class)));
        // Nothing is sent before the player has answered the one question about it (question()).
        own(ThorFamily.ONLINE, "ghosts", false, () -> !server.isEmpty(), on -> haunt());
        press(ThorFamily.FOLDER, () -> saves.enabled() ? saves.status() : "Choose a folder", () -> true, () -> {
            if (saves.enabled()) saves.syncAsync(); else saves.pick();
        });
        press(ThorFamily.FOLDER_STOP, () -> "Stop", saves::enabled, saves::clear);
        settings.add(new ThorPanelView.Setting() {
            private final File off = new File(activity.getFilesDir(), "no-auto-update"); // the updater's own mark
            @Override public String name() { return ThorFamily.UPDATES; }
            @Override public String value() { return off.exists() ? "Off" : "On"; }
            @Override public void step(int direction) {
                try {
                    if (!off.delete()) off.createNewFile();
                } catch (IOException refused) {
                    Log.w(TAG, "no-auto-update", refused);
                }
            }
            @Override public boolean there() { return ThorConfig.RELEASED; }
        });
        press(ThorFamily.FEEDBACK, () -> "Open the form", () -> ThorConfig.RELEASED, () -> {
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/" + ThorConfig.REPO + "/issues/new/choose")));
            } catch (ActivityNotFoundException noBrowser) {
                Log.w(TAG, "feedback", noBrowser);
            }
        });
        press(ThorFamily.CRASH, () -> "From " + crash.when(), () -> crash.when() != null, crash::share);
        return settings;
    }

    private void haunt() {
        if (resumed && !server.isEmpty() && prefs.getBoolean("ghosts", false)) ghosts.start(server);
        else ghosts.stop();
    }

    /** The player's choice, or this game's own where that mode is not offered (any more). */
    private int mode() {
        int chosen = prefs.getInt("mode", ThorConfig.MODE);
        return chosen >= 0 && chosen < ThorFamily.MODES.length && (ThorConfig.MODES >> chosen & 1) != 0 ? chosen : ThorConfig.MODE;
    }

    private void caps(int kind) {
        ThorButtons.set(prefs, kind);
        ThorNative.buttonCaps(kind);
    }

    private void press(String name, Supplier<String> value, BooleanSupplier there, Runnable what) {
        settings.add(new ThorPanelView.Setting() {
            @Override public String name() { return name; }
            @Override public String value() { return value.get(); }
            @Override public void step(int direction) { what.run(); }
            @Override public boolean action() { return true; }
            @Override public boolean there() { return there.getAsBoolean(); }
        });
    }

    private void own(String name, String key, boolean initial, BooleanSupplier there, Consumer<Boolean> apply) {
        settings.add(new ThorPanelView.Setting() {
            @Override public String name() { return name; }
            @Override public String value() { return prefs.getBoolean(key, initial) ? "On" : "Off"; }
            @Override public void step(int direction) {
                boolean on = !prefs.getBoolean(key, initial);
                prefs.edit().putBoolean(key, on).apply();
                apply.accept(on);
            }
            @Override public boolean there() { return there.getAsBoolean(); }
        });
    }

    // ---- ThorSecondScreen.Panel

    @Override public View create(Context context) {
        fit = ThorFit.load(activity);
        panel = new ThorPanelView(context, this);
        lower = new ThorLowerView(context, panel, panel::busy, this::surface);
        return lower;
    }

    @Override public void gone() {
        if (panel != null) panel.release();
        panel = null;
        lower = null;
        demo = null;
        asking = false;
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
