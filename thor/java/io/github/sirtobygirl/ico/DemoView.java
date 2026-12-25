package io.github.sirtobygirl.ico;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/** Draws DemoWorld on the lower screen while the game is not there yet, in lines of our own. */
@SuppressLint("ViewConstructor")
final class DemoView extends View {
    private static final int FLOOR = 0xff0c0e0d, SEAM = 0xff181c1a, STONE = 0xffcfc8b6, PALE = 0xffeeeae0, DIM = 0xff868a82, RED = 0xffb3472c;
    private final DemoWorld world = new DemoWorld(System.nanoTime());
    private final SharedPreferences prefs;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF box = new RectF();
    private final Shader glow = new RadialGradient(0, 0, 1, new int[] {0xb0ffffff, 0x40f4f8ff, 0x00f4f8ff}, null, Shader.TileMode.CLAMP);
    private final Shader dark = new RadialGradient(0, 0, 1, new int[] {0xff000000, 0xe0050308, 0x00100818}, new float[] {0, .6f, 1}, Shader.TileMode.CLAMP);
    private float scale = 1, left, top, time, steps;
    private long last;
    private boolean begun;

    DemoView(Context context, SharedPreferences prefs) {
        super(context);
        this.prefs = prefs;
        world.best = prefs.getInt("demo-best", 0);
        setBackgroundColor(0xff000000);
        paint.setTypeface(Typeface.create("serif", Typeface.NORMAL));
    }

    /** The best score kept, when the game takes over. */
    void done() { prefs.edit().putInt("demo-best", world.best).apply(); }

    @Override protected void onDraw(Canvas canvas) {
        long now = System.nanoTime();
        float dt = last == 0 ? 0 : Math.min(.05f, (now - last) / 1e9f);
        last = now;
        time += dt;
        float beforeX = world.x, beforeY = world.y;
        if (begun) world.step(dt);
        steps += Math.min(20, Math.hypot(world.x - beforeX, world.y - beforeY));
        scale = Math.min(getWidth() / DemoWorld.W, getHeight() / DemoWorld.H);
        left = (getWidth() - DemoWorld.W * scale) / 2;
        top = (getHeight() - DemoWorld.H * scale) / 2;
        canvas.save();
        canvas.translate(left, top);
        canvas.scale(scale, scale);
        drawRoom(canvas);
        for (DemoWorld.Shadow s : world.shadows) drawShadow(canvas, s);
        drawHer(canvas);
        drawHim(canvas);
        text(canvas, begun ? "Room " + world.room : "While your disc is read", 60, 40, 34, STONE, Paint.Align.LEFT);
        text(canvas, world.score + "   best " + world.best, DemoWorld.W - 60, 40, 34, DIM, Paint.Align.RIGHT);
        if (!begun) {
            text(canvas, "Hold a finger on the floor to walk. She follows.", DemoWorld.W / 2, 930, 36, PALE, Paint.Align.CENTER);
            text(canvas, "Tap a shadow close by to strike it. Bring her to the door.", DemoWorld.W / 2, 980, 36, PALE, Paint.Align.CENTER);
        } else if (world.over) {
            text(canvas, "They have taken her", DemoWorld.W / 2, 500, 64, PALE, Paint.Align.CENTER);
            text(canvas, "Tap to try again", DemoWorld.W / 2, 570, 36, DIM, Paint.Align.CENTER);
        }
        canvas.restore();
        postInvalidateDelayed(16);
    }

    private void drawRoom(Canvas canvas) {
        float wall = DemoWorld.WALL;
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(FLOOR);
        canvas.drawRect(wall, wall, DemoWorld.W - wall, DemoWorld.H - wall, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2);
        paint.setColor(SEAM);
        for (int row = 0; row * 96 + wall < DemoWorld.H - wall; row++) {
            float y = wall + row * 96, end = Math.min(DemoWorld.H - wall, y + 96);
            canvas.drawLine(wall, y, DemoWorld.W - wall, y, paint);
            for (float x = wall + (row % 2 == 0 ? 140 : 70); x < DemoWorld.W - wall; x += 140) canvas.drawLine(x, y, x, end, paint);
        }
        paint.setStrokeWidth(4);
        paint.setColor(0xff4a504b);
        canvas.drawRect(wall, wall, DemoWorld.W - wall, DemoWorld.H - wall, paint);
        glow(canvas, glow, world.doorX, world.doorY, 170 + 12 * (float) Math.sin(time * 2));
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(PALE);
        canvas.drawRect(world.doorX - 7, world.doorY - 62, world.doorX + 7, world.doorY + 62, paint);
        if (!world.shadows.isEmpty() || world.taken) glow(canvas, dark, world.poolX, world.poolY, 120 + 8 * (float) Math.sin(time * 5));
        for (DemoWorld.Pillar p : world.pillars) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xff232826);
            canvas.drawCircle(p.x(), p.y(), p.radius(), paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(3);
            paint.setColor(0xff5b625c);
            canvas.drawCircle(p.x(), p.y(), p.radius(), paint);
            canvas.drawCircle(p.x(), p.y(), p.radius() * .7f, paint);
        }
        if (world.light > 0) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor((int) (world.light * 200) << 24 | 0xeef0e8);
            canvas.drawRect(0, 0, DemoWorld.W, DemoWorld.H, paint);
        }
    }

    private void glow(Canvas canvas, Shader shader, float x, float y, float radius) {
        canvas.save();
        canvas.translate(x, y);
        canvas.scale(radius, radius);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xff000000);
        paint.setShader(shader);
        canvas.drawCircle(0, 0, 1, paint);
        paint.setShader(null);
        canvas.restore();
    }

    private void drawHer(Canvas canvas) {
        glow(canvas, glow, world.herX, world.herY, 64);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xffffffff);
        path.rewind();
        float sway = (float) Math.sin(time * 3) * 3;
        path.moveTo(world.herX, world.herY - 30);
        path.quadTo(world.herX + 16, world.herY, world.herX + 19 + sway, world.herY + 26);
        path.quadTo(world.herX, world.herY + 34, world.herX - 19 + sway, world.herY + 26);
        path.quadTo(world.herX - 16, world.herY, world.herX, world.herY - 30);
        canvas.drawPath(path, paint);
        canvas.drawCircle(world.herX, world.herY - 34, 11, paint);
        if (world.hand) line(canvas, world.herX, world.herY - 6, world.x, world.y - 4, 4, 0xffe8e2d2);
    }

    private void drawHim(Canvas canvas) {
        float x = world.x, y = world.y, leg = (float) Math.sin(steps * .09f) * 11;
        line(canvas, x - 7, y + 12, x - 7 + world.faceX * leg, y + 34 + Math.min(0, leg) * .3f, 7, 0xffd9c9a8);
        line(canvas, x + 7, y + 12, x + 7 - world.faceX * leg, y + 34 + Math.min(0, -leg) * .3f, 7, 0xffd9c9a8);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(RED);
        box.set(x - 15, y - 16, x + 15, y + 18);
        canvas.drawRoundRect(box, 8, 8, paint);
        paint.setColor(0xffd9c9a8);
        canvas.drawCircle(x, y - 28, 13, paint);
        for (int side = -1; side <= 1; side += 2) {
            line(canvas, x + side * 10, y - 36, x + side * 21, y - 42, 5, PALE);
            line(canvas, x + side * 21, y - 42, x + side * 23, y - 53, 4, PALE);
        }
        double turn = Math.atan2(world.faceY, world.faceX) + (world.swing > 0 ? (.16 - world.swing) * 9 : .6);
        float reach = world.swing > 0 ? 92 : 40;
        line(canvas, x + (float) Math.cos(turn) * 14, y + (float) Math.sin(turn) * 14, x + (float) Math.cos(turn) * reach,
                y + (float) Math.sin(turn) * reach, 6, 0xffa07a4a);
    }

    private void drawShadow(Canvas canvas, DemoWorld.Shadow s) {
        float rise = Math.min(1, s.age / .8f), thin = s.struck > 0 ? .75f : 1;
        glow(canvas, dark, s.x, s.y, 62 * rise * thin);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3);
        paint.setColor(0xff5a4668);
        path.rewind();
        for (int i = 0; i <= 16; i++) {
            double a = i * Math.PI / 8;
            float r = (34 + 7 * (float) Math.sin(a * 3 + time * 7 + s.age)) * rise * thin;
            float px = s.x + (float) Math.cos(a) * r, py = s.y + (float) Math.sin(a) * r;
            if (i == 0) path.moveTo(px, py);
            else path.lineTo(px, py);
        }
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xfff2ecff);
        canvas.drawCircle(s.x - 9, s.y - 8, 4 * rise, paint);
        canvas.drawCircle(s.x + 9, s.y - 8, 4 * rise, paint);
    }

    private void line(Canvas canvas, float x, float y, float toX, float toY, float width, int colour) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(width);
        paint.setColor(colour);
        canvas.drawLine(x, y, toX, toY, paint);
    }

    private void text(Canvas canvas, String words, float x, float y, float size, int colour, Paint.Align align) {
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(size);
        paint.setTextAlign(align);
        paint.setColor(colour);
        canvas.drawText(words, x, y, paint);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent event) {
        float x = (event.getX() - left) / scale, y = (event.getY() - top) / scale;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                if (world.over) world.begin();
                begun = true;
                if (!world.strike(x, y)) go(x, y);
            }
            case MotionEvent.ACTION_MOVE -> { if (world.going) go(x, y); }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> world.going = false;
            default -> { }
        }
        return true;
    }

    private void go(float x, float y) {
        world.goalX = x;
        world.goalY = y;
        world.going = true;
    }
}
