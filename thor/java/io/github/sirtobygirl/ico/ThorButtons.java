package io.github.sirtobygirl.ico;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.IntConsumer;

/** Which caps the handheld's A, B, X and Y have, so that the game's button prompts look like them. */
public final class ThorButtons {
    public static final String[] WORDS = {"As the game has them", "White", "Black", "Coloured"};
    private static final String KEY = "buttons";
    private static final int COLOURED = 3;

    private ThorButtons() {}

    public static int get(SharedPreferences prefs) { return Math.max(0, Math.min(WORDS.length - 1, prefs.getInt(KEY, COLOURED))); }
    public static void set(SharedPreferences prefs, int kind) { prefs.edit().putInt(KEY, kind).apply(); }
    public static boolean asked(SharedPreferences prefs) { return prefs.contains(KEY); }

    /** The question for the lower screen, once: the three kinds as they sit on the handheld. It never takes the controller. */
    @SuppressLint("ClickableViewAccessibility")
    public static View question(Context context, IntConsumer answer) {
        LinearLayout page = new LinearLayout(context), row = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER);
        page.setBackgroundColor(0xf0141618);
        page.setOnTouchListener((view, event) -> true);
        page.addView(words(context, "Which buttons does your handheld have?", 24, 0xffe8dcc0));
        page.addView(words(context, "The game's button prompts will match them.", 16, 0xffa8a090));
        page.addView(row, new LinearLayout.LayoutParams(-1, -2));
        for (int kind = 1; kind < WORDS.length; kind++) {
            int choice = kind;
            LinearLayout option = new LinearLayout(context);
            option.setOrientation(LinearLayout.VERTICAL);
            option.addView(new Caps(context, kind), new LinearLayout.LayoutParams(-1, Math.round(170 * context.getResources().getDisplayMetrics().density)));
            option.addView(words(context, WORDS[kind], 18, 0xffe8dcc0));
            option.setOnClickListener(view -> answer.accept(choice));
            row.addView(option, new LinearLayout.LayoutParams(0, -2, 1));
        }
        return page;
    }

    /** Said once, before anything is sent: what being online shows of the player. Yes comes first; after that nothing online asks again. */
    @SuppressLint("ClickableViewAccessibility")
    public static View online(Context context, java.util.function.Consumer<Boolean> answer) {
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER);
        page.setBackgroundColor(0xf0141618);
        page.setOnTouchListener((view, event) -> true);
        page.addView(words(context, "You are not alone here", 24, 0xffe8dcc0));
        page.addView(words(context, "Others who play appear as ghosts, and you appear to them:\nwhere you walk, under a made-up name. Nothing else is shared.", 16, 0xffa8a090));
        for (boolean yes : new boolean[] {true, false}) {
            TextView button = words(context, yes ? "PLAY ONLINE" : "NOT NOW", 20, yes ? 0xffe8dcc0 : 0xffa8a090);
            int room = Math.round(18 * context.getResources().getDisplayMetrics().density);
            button.setPadding(room, room, room, room);
            button.setOnClickListener(view -> answer.accept(yes));
            page.addView(button, new LinearLayout.LayoutParams(-1, -2));
        }
        return page;
    }

    private static TextView words(Context context, String words, int size, int colour) {
        TextView view = new TextView(context);
        view.setText(words);
        view.setTextSize(size);
        view.setTextColor(colour);
        view.setGravity(Gravity.CENTER);
        return view;
    }

    @SuppressLint("ViewConstructor")
    private static final class Caps extends View {
        private static final String LETTERS = "XYAB";
        private static final float[][] AT = {{0, -1}, {-1, 0}, {1, 0}, {0, 1}};
        private static final int[] COLOURS = {0xff1e6cd6, 0xff34a046, 0xffd62828, 0xfff2c000};
        private final int kind;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Caps(Context context, int kind) {
            super(context);
            this.kind = kind;
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextAlign(Paint.Align.CENTER);
        }

        @Override protected void onDraw(Canvas canvas) {
            float size = Math.min(getWidth(), getHeight()), radius = size * .15f, away = size * .29f;
            paint.setTextSize(radius * 1.3f);
            for (int i = 0; i < 4; i++) {
                float x = getWidth() / 2f + AT[i][0] * away, y = getHeight() / 2f + AT[i][1] * away;
                paint.setColor(0xff77757f);
                canvas.drawCircle(x, y, radius * 1.08f, paint);
                paint.setColor(kind == 1 ? 0xfff5f5f5 : kind == 2 ? 0xff0f0e17 : COLOURS[i]);
                canvas.drawCircle(x, y, radius, paint);
                paint.setColor(kind == 1 ? 0xff121216 : 0xffffffff);
                canvas.drawText(LETTERS.substring(i, i + 1), x, y - (paint.ascent() + paint.descent()) / 2, paint);
            }
        }
    }
}
