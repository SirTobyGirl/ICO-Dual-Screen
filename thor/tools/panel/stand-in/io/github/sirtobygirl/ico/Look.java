package io.github.sirtobygirl.ico;

import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.MotionEvent;
import android.view.View;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Draws the lower screen's pages into pictures on the PC: look.sh OUTFOLDER ROOMDUMP. */
public final class Look implements ThorPanelView.Game {
    private static File out;
    private final ThorMap map;
    private final ThorTogether together = new ThorTogether();
    private final ThorGhosts ghosts = new ThorGhosts(prefs());

    private Look(File folder) { map = new ThorMap(folder, () -> {}); }

    static SharedPreferences prefs() {
        return new SharedPreferences() {
            public String getString(String key, String initial) { return initial; }
            public boolean getBoolean(String key, boolean initial) { return initial; }
            public int getInt(String key, int initial) { return initial; }
            public Editor edit() {
                return new Editor() {
                    public Editor putString(String key, String value) { return this; }
                    public Editor putInt(String key, int value) { return this; }
                    public Editor putBoolean(String key, boolean value) { return this; }
                    public void apply() {}
                };
            }
        };
    }

    public void button(int bits, boolean down) {}
    public String states() { return "2\tst14a (BAR)\t4210\t1766600000\t\n0\n1\tst09a (WINDMILL)\t8000\t1766600000\t\n"; }
    public void saveState(int slot) {}
    public void loadState(int slot) {}
    public float[] marks() { return ThorNative.marks; }
    public ThorMap map() { return map; }
    public ThorTogether together() { return together; }
    public String server() { return "wss://nowhere"; }
    public ThorGhosts ghosts() { return ghosts; }
    private int hidden, kept;
    public boolean canHide() { return true; }
    public void hide() { hidden++; }
    public void keep() { kept++; }
    public String about() { return "ICO Dual Screen 0.1"; }

    public List<ThorPanelView.Setting> settings() {
        List<ThorPanelView.Setting> rows = new ArrayList<>();
        String[][] all = {{ThorFamily.CRASH, "From 25 Dec 02:25", "x"}, {ThorFamily.FOLDER, "Choose a folder", "x"}, {ThorFamily.ONLINE, "On"},
                {ThorFamily.ALIGN, "Start", "x"}, {ThorFamily.HIDE, "Off"}, {ThorFamily.LIGHTS, "On"}, {ThorFamily.BUTTONS, "Coloured"},
                {ThorFamily.MODE, "Performance"}, {ThorFamily.FOLDER_STOP, "Stop", "x"}, {ThorFamily.UPDATES, "On"}, {ThorFamily.FEEDBACK, "Open the form", "x"}};
        for (String[] one : all) rows.add(new ThorPanelView.Setting() {
            public String name() { return one[0]; }
            public String value() { return one[1]; }
            public void step(int direction) {}
            public boolean action() { return one.length > 2; }
        });
        return rows;
    }

    private static void picture(View view, String name) throws IOException {
        Bitmap bitmap = Bitmap.createBitmap(1240, 1080, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        java.awt.Graphics2D black = bitmap.image.createGraphics();
        black.setColor(java.awt.Color.BLACK);
        black.fillRect(0, 0, 1240, 1080);
        view.draw(canvas);
        javax.imageio.ImageIO.write(bitmap.image, "png", new File(out, name + ".png"));
    }

    private static void tap(View view, float x, float y) {
        view.onTouchEvent(new MotionEvent(MotionEvent.ACTION_DOWN, x, y));
        view.onTouchEvent(new MotionEvent(MotionEvent.ACTION_UP, x, y));
        view.draw(new Canvas(Bitmap.createBitmap(1240, 1080, Bitmap.Config.ARGB_8888))); // where the buttons are now
    }

    private static float[] floats(DataInputStream in) throws IOException {
        float[] values = new float[in.readInt()];
        for (int i = 0; i < values.length; i++) values[i] = in.readFloat();
        return values;
    }

    private static void set(Object of, String field, Object value) throws ReflectiveOperationException {
        var f = of.getClass().getDeclaredField(field);
        f.setAccessible(true);
        f.set(of, value);
    }

    private void other(int id, String name, boolean now, float x, float z, boolean girl) {
        ThorGhosts.Other o = new ThorGhosts.Other(name, now);
        o.x = x;
        o.z = z;
        o.girlX = x + 90;
        o.girlZ = z + 60;
        o.girl = girl;
        o.seen = true;
        ghosts.others().put(id, o);
    }

    public static void main(String[] args) {
        try {
            draw(args);
            System.exit(0);
        } catch (Throwable wrong) { // the views' threads would keep it running
            wrong.printStackTrace();
            System.exit(1);
        }
    }

    private static void draw(String[] args) throws Exception {
        out = new File(args[0]);
        out.mkdirs();
        float[] values;
        String room;
        try (DataInputStream in = new DataInputStream(new FileInputStream(args[1]))) {
            values = java.util.Arrays.copyOf(floats(in), ThorState.VALUES);
            ThorNative.marks = floats(in);
            ThorNative.plan = floats(in);
            ThorNative.place = floats(in);
            room = in.readUTF();
        }
        Look look = new Look(Files.createTempDirectory("look").toFile());
        ThorState state = new ThorState(values);
        Thread.sleep(200);
        look.map.follow(state, room);
        for (int i = 0; i < 100 && look.map.here().picture == null; i++) Thread.sleep(50);
        look.other(1, "Quiet Heron", true, state.x + 700, state.z - 300, true);
        look.other(2, "Restless Bell", true, state.x - 900, state.z + 350, false);
        look.other(3, "Weary Moth", false, state.x + 250, state.z + 700, true);
        ThorPanelView panel = new ThorPanelView(null, look);
        panel.show(state, room);
        picture(panel, "castle");
        tap(panel, 460, 1020);
        picture(panel, "states");
        tap(panel, 1100, 1020);
        picture(panel, "settings");
        tap(panel, 780, 1020);
        picture(panel, "together");
        tap(panel, 600, 520);
        for (float x : new float[] {90, 330, 680}) tap(panel, x, 360);
        picture(panel, "code");
        for (int i = 0; i < 4; i++) tap(panel, 200, 850);
        set(look.together, "hosting", true);
        set(look.together, "code", "KQ7RWM");
        Map<String, String> steps = Map.of("WAITING", "waiting", "STARTING", "starting", "PLAYING", "playing", "FAILED", "failed");
        set(look.together, "percent", 40);
        set(look.together, "trouble", "The other player left");
        for (var step : steps.entrySet()) {
            set(look.together, "step", ThorTogether.Step.valueOf(step.getKey()));
            picture(panel, step.getValue());
        }
        DemoView demo = new DemoView(null, prefs());
        picture(demo, "demo-0");
        demo.onTouchEvent(new MotionEvent(MotionEvent.ACTION_DOWN, 700, 600));
        for (int i = 1; i <= 90; i++) {
            Thread.sleep(50);
            Bitmap unseen = Bitmap.createBitmap(1240, 1080, Bitmap.Config.ARGB_8888);
            demo.draw(new Canvas(unseen));
            if (i == 60 || i == 90) picture(demo, "demo-" + i / 30);
        }
        if (look.hidden != 0 || look.kept != 3) throw new AssertionError("tabs: hidden " + look.hidden + ", kept " + look.kept);
        tap(panel, 780, 1020);
        if (look.hidden != 1) throw new AssertionError("the open tab does not hide");
        System.out.println("tabs right");
    }
}
