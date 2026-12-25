package io.github.sirtobygirl.ico;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Lines the two screens up by eye: a bridge on tall piers, drawn once in 3D and shown through both screens as through two windows.
 * The player moves the lower window until piers, braces and rings run straight on behind the hinge.
 */
public final class AlignActivity extends Activity implements ThorSecondScreen.Panel {
    private ThorFit fit;
    private ThorSecondScreen screen;
    private Scene top, lower;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        fit = ThorFit.load(this);
        top = new Scene(this, fit, false);
        setContentView(top);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController bars = top.getWindowInsetsController();
            if (bars != null) {
                bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                bars.hide(WindowInsets.Type.systemBars());
            }
        }
        screen = new ThorSecondScreen(this, this);
    }

    @Override protected void onResume() {
        super.onResume();
        screen.start();
    }

    @Override protected void onPause() {
        screen.stop();
        super.onPause();
    }

    /** The lower picture follows the key: up is a wider gap, right a bigger picture or one further right. */
    private void move(float width, float gap, float side) {
        fit.move(width, gap, side);
        redraw();
    }

    private void redraw() {
        top.invalidate();
        if (lower != null) lower.invalidate();
    }

    private void keep() {
        fit.save(this);
        finish();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN, first = down && event.getRepeatCount() == 0;
        float step = event.getRepeatCount() > 8 ? 1 : .25f;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_UP -> { if (down) move(0, step, 0); }
            case KeyEvent.KEYCODE_DPAD_DOWN -> { if (down) move(0, -step, 0); }
            case KeyEvent.KEYCODE_DPAD_LEFT -> { if (down) move(step, 0, 0); }
            case KeyEvent.KEYCODE_DPAD_RIGHT -> { if (down) move(-step, 0, 0); }
            case KeyEvent.KEYCODE_BUTTON_L1 -> { if (down) move(0, 0, step); }
            case KeyEvent.KEYCODE_BUTTON_R1 -> { if (down) move(0, 0, -step); }
            case KeyEvent.KEYCODE_BUTTON_Y -> { if (first) { fit.reset(); redraw(); } }
            case KeyEvent.KEYCODE_BUTTON_A -> { if (first) keep(); }
            case KeyEvent.KEYCODE_BUTTON_B -> { if (first) finish(); }
            default -> { return super.dispatchKeyEvent(event); }
        }
        return true;
    }

    // ---- ThorSecondScreen.Panel

    @Override public View create(Context context) {
        FrameLayout root = new FrameLayout(context);
        root.addView(lower = new Scene(context, fit, true), new FrameLayout.LayoutParams(-1, -1));
        GridLayout keys = new GridLayout(context);
        keys.setColumnCount(4);
        key(keys, "Gap \u2212", () -> move(0, -.25f, 0));
        key(keys, "Gap +", () -> move(0, .25f, 0));
        key(keys, "Smaller", () -> move(.25f, 0, 0));
        key(keys, "Bigger", () -> move(-.25f, 0, 0));
        key(keys, "\u25c0", () -> move(0, 0, .25f));
        key(keys, "\u25b6", () -> move(0, 0, -.25f));
        key(keys, "Reset", () -> { fit.reset(); redraw(); });
        key(keys, "Save", this::keep);
        root.addView(keys, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        return root;
    }

    private static void key(ViewGroup keys, String name, Runnable press) {
        Button button = new Button(keys.getContext());
        button.setText(name);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setTextColor(0xffe8dcc0);
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff3a352b));
        button.setOnClickListener(view -> press.run());
        keys.addView(button);
    }

    @Override public void gone() { lower = null; }

    /** One of the two windows on the scene. Lengths on the picture are parts of the top screen's width, from its middle, y down. */
    private static final class Scene extends View {
        private static final float LENS = .9f, EYE_Y = 3.2f;
        private final ThorFit fit;
        private final boolean below;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint words = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final List<Face> faces = new ArrayList<>();
        private final Path path = new Path();

        private record Face(float[] points, int colour, float far) {}

        Scene(Context context, ThorFit fit, boolean below) {
            super(context);
            this.fit = fit;
            this.below = below;
            line.setStyle(Paint.Style.STROKE);
            words.setColor(0xffe8dcc0);
            words.setTextAlign(Paint.Align.CENTER);
            build();
            faces.sort((a, b) -> Float.compare(b.far, a.far));
        }

        /** The bridge runs away to the right; the water lies far below, on the lower screen. x right, y up, z away. */
        private void build() {
            for (int i = 0; i < 7; ++i) {
                float x = -4.6f + i * 1.9f, z = 8 + i * 1.5f;
                box(x - .28f, -9, z - .28f, x + .28f, 3.6f, z + .28f, 0xffb9a37c);          // the pier
                box(x - .42f, -.2f, z - .42f, x + .42f, .1f, z + .42f, 0xffd8c08a);         // a ledge around it
                box(x - .42f, -4.4f, z - .42f, x + .42f, -4.1f, z + .42f, 0xffd8c08a);
                if (i == 6) continue;
                float x2 = x + 1.9f, z2 = z + 1.5f;
                for (int k = 0; k < 3; ++k) {                                               // braces from pier to pier
                    beam(x, 3 - k * 4, z, x2, -1 - k * 4, z2, .1f, 0xff8fb0b8);
                    beam(x, -1 - k * 4, z, x2, 3 - k * 4, z2, .1f, 0xffb87a5a);
                }
                beam(x, 3.75f, z, x2, 3.75f, z2, .22f, 0xffe0d2ac);                         // the deck
            }
        }

        private void box(float x0, float y0, float z0, float x1, float y1, float z1, int colour) {
            quad(shade(colour, 1), x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0);
            if (x0 > 0) quad(shade(colour, .55f), x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0);
            if (x1 < 0) quad(shade(colour, .55f), x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0);
            if (y1 < EYE_Y) quad(shade(colour, 1.2f), x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1);
            if (y0 > EYE_Y) quad(shade(colour, .4f), x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1);
        }

        private void beam(float x0, float y0, float z0, float x1, float y1, float z1, float half, int colour) {
            quad(colour, x0, y0 - half, z0, x1, y1 - half, z1, x1, y1 + half, z1, x0, y0 + half, z0);
        }

        private void quad(int colour, float... at) {
            float[] points = new float[8];
            float far = 0;
            for (int i = 0; i < 4; ++i) {
                float z = at[i * 3 + 2];
                points[i * 2] = at[i * 3] / z * LENS;
                points[i * 2 + 1] = (EYE_Y - at[i * 3 + 1]) / z * LENS - .12f;
                far += z / 4;
            }
            faces.add(new Face(points, colour, far));
        }

        private static int shade(int colour, float by) {
            return Color.rgb(Math.min(255, Math.round(Color.red(colour) * by)), Math.min(255, Math.round(Color.green(colour) * by)),
                    Math.min(255, Math.round(Color.blue(colour) * by)));
        }

        @Override protected void onDraw(Canvas canvas) {
            float width = getWidth(), height = getHeight();
            canvas.drawColor(0xff23282b);
            canvas.save();
            if (below) {
                // The top screen is 16:9 here whatever the picture in it.
                float scale = width / fit.width;
                canvas.translate(width / 2 - fit.side * scale, -(9 / 32f + fit.gap) * scale);
                canvas.scale(scale, scale);
            } else {
                canvas.translate(width / 2, height / 2);
                canvas.scale(width, width);
            }
            for (Face face : faces) {
                path.rewind();
                path.moveTo(face.points[0], face.points[1]);
                for (int i = 2; i < 8; i += 2) path.lineTo(face.points[i], face.points[i + 1]);
                path.close();
                fill.setColor(face.colour);
                canvas.drawPath(path, fill);
            }
            // Rings around the hinge, and lines through it: a wrong gap bends them, a wrong size makes a step that grows sideways.
            line.setStrokeWidth(.0022f);
            for (int i = 1; i <= 3; ++i) {
                line.setColor(i == 2 ? 0xffffd56a : 0xffffffff);
                canvas.drawCircle(0, 9 / 32f, .085f * i, line);
            }
            line.setColor(0xff6ae0ff);
            for (int i = -2; i <= 2; ++i) canvas.drawLine(i * .12f, -.3f, i * .12f, 1.2f, line);
            line.setColor(0xffff7a6a);
            canvas.drawLine(-.5f, -.219f, .7f, .981f, line);
            canvas.drawLine(.5f, -.219f, -.7f, .981f, line);
            canvas.restore();
            if (below) return;
            fill.setColor(0xe0181b1d);
            canvas.drawRect(0, 0, width, height * .195f, fill);
            words.setTextSize(height * .036f);
            canvas.drawText("Hold it as you play. Line up the coloured lines, rings and piers across the hinge.", width / 2, height * .06f, words);
            canvas.drawText(String.format(Locale.ROOT, "Gap %.1f mm    \u00b7    Lower screen %.1f mm wide    \u00b7    Sideways %.1f mm",
                    fit.gap * ThorFit.TOP_MM, fit.width * ThorFit.TOP_MM, fit.side * ThorFit.TOP_MM), width / 2, height * .115f, words);
            canvas.drawText("D-pad up/down: gap    \u00b7    left/right: smaller, bigger    \u00b7    L1/R1: sideways    \u00b7    Y reset    \u00b7    A save    \u00b7    B leave",
                    width / 2, height * .17f, words);
        }
    }
}
