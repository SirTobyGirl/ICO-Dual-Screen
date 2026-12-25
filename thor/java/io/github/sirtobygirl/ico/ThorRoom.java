package io.github.sirtobygirl.ico;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * One room of the castle from above: the floors and walls the game itself uses for collision, read while it runs. In the game's
 * room x and z lie flat and y grows downwards; a boy is about 150 high.
 */
public final class ThorRoom {
    /** Everything the player has not come near stays dark: a trail of cells walked, each lifting the dark around it. */
    public static final float CELL = 200, SIGHT = 1800;
    private static final int FIXED = 0, WALL = 2;
    private static final float ABYSS = 3500, STOREY = 260;

    private record Shape(int kind, int attribute, float y, float[] at) {}

    /** A drawn plan: "scale" pixels to a unit, its corner at left, top. */
    public record Picture(Bitmap bitmap, float left, float top, float scale, float level) {}

    private final List<Shape> floors = new ArrayList<>(), walls = new ArrayList<>();
    private float left, top, right, bottom;

    public ThorRoom(float[] plan) {
        for (int at = 0; at + 3 <= plan.length; ) {
            int kind = (int) plan[at], attribute = (int) plan[at + 1], corners = (int) plan[at + 2];
            if (corners < 3 || corners > 4 || at + 3 + corners * 3 > plan.length) break;
            float y = 0;
            float[] flat = new float[corners * 2];
            for (int i = 0; i < corners; i++) {
                flat[i * 2] = plan[at + 3 + i * 3];
                flat[i * 2 + 1] = plan[at + 5 + i * 3];
                y += plan[at + 4 + i * 3] / corners;
            }
            (kind == WALL ? walls : floors).add(new Shape(kind, attribute, y, flat));
            at += 3 + corners * 3;
        }
        floors.sort((a, b) -> Float.compare(b.y, a.y)); // y grows downwards: the lowest first
    }

    /** The part worth showing: what was seen, and never the wide catch-floors far below. */
    private void bounds(Set<Long> seen) {
        left = top = Float.MAX_VALUE;
        right = bottom = -Float.MAX_VALUE;
        for (long cell : seen) {
            float x = cellX(cell) * CELL, z = cellZ(cell) * CELL;
            left = Math.min(left, x - SIGHT);
            right = Math.max(right, x + CELL + SIGHT);
            top = Math.min(top, z - SIGHT);
            bottom = Math.max(bottom, z + CELL + SIGHT);
        }
    }

    /** Draws the room as seen from height y; "most" is the longest side in pixels. Any thread. */
    public Picture draw(Set<Long> seen, float y, int most, float finest) {
        if (seen.isEmpty()) return null;
        bounds(seen);
        float scale = Math.min(finest, most / Math.max(right - left, bottom - top));
        Bitmap bitmap = Bitmap.createBitmap(Math.max(1, Math.round((right - left) * scale)),
                Math.max(1, Math.round((bottom - top) * scale)), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.scale(scale, scale);
        canvas.translate(-left, -top);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStrokeJoin(Paint.Join.ROUND);
        Path path = new Path();
        for (Shape floor : floors) {
            float below = floor.y - y; // how far under the boy's height
            if (below > ABYSS) continue;
            outline(path, floor.at);
            boolean above = below < -STOREY;
            paint.setColor(above ? 0x30d6cfbd : floor.kind == FIXED ? stone(below) : 0xff7d9188);
            paint.setStyle(above ? Paint.Style.STROKE : Paint.Style.FILL_AND_STROKE);
            paint.setStrokeWidth(above ? 14 : 4); // the stroke closes the seams between neighbours
            canvas.drawPath(path, paint);
        }
        // Walls only where there is ground beside them: the game's own barriers run on far outside.
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));
        paint.setStyle(Paint.Style.STROKE);
        for (Shape wall : walls) {
            if ((wall.attribute & 0xff) != 0 || (wall.attribute & 0x300) == 0x300) continue; // steps, and lines only Yorda or the Shadows mind
            float away = Math.abs(wall.y - y);
            paint.setColor(away < 700 ? 0xd0221f1a : 0x60221f1a);
            paint.setStrokeWidth(away < 700 ? 26 : 16);
            canvas.drawLine(wall.at[0], wall.at[1], wall.at[4], wall.at[5], paint);
            canvas.drawLine(wall.at[2], wall.at[3], wall.at[4], wall.at[5], paint);
        }
        paint.setStyle(Paint.Style.FILL);
        Bitmap dark = Bitmap.createBitmap(Math.max(1, bitmap.getWidth() / 4), Math.max(1, bitmap.getHeight() / 4), Bitmap.Config.ARGB_8888);
        Canvas light = new Canvas(dark);
        light.scale(scale / 4, scale / 4);
        light.translate(-left, -top);
        Paint lamp = new Paint();
        lamp.setShader(new RadialGradient(0, 0, SIGHT, new int[] {Color.BLACK, Color.BLACK, Color.TRANSPARENT},
                new float[] {0, .55f, 1}, Shader.TileMode.CLAMP));
        for (long cell : seen) {
            light.save();
            light.translate((cellX(cell) + .5f) * CELL, (cellZ(cell) + .5f) * CELL);
            light.drawCircle(0, 0, SIGHT, lamp);
            light.restore();
        }
        canvas.setMatrix(null);
        Paint keep = new Paint(Paint.FILTER_BITMAP_FLAG);
        keep.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        canvas.drawBitmap(dark, null, new android.graphics.Rect(0, 0, bitmap.getWidth(), bitmap.getHeight()), keep);
        dark.recycle();
        return new Picture(bitmap, left, top, scale, y);
    }

    private static void outline(Path path, float[] at) {
        path.rewind();
        path.moveTo(at[0], at[1]);
        for (int i = 2; i < at.length; i += 2) path.lineTo(at[i], at[i + 1]);
        path.close();
    }

    /** Pale where the boy stands, sinking into a green dusk below. */
    private static int stone(float below) {
        float t = Math.max(0, Math.min(1, (below - 80) / 2400));
        t = (float) Math.sqrt(t);
        return Color.rgb(Math.round(206 + (30 - 206) * t), Math.round(198 + (40 - 198) * t), Math.round(178 + (37 - 178) * t));
    }

    public static boolean near(Set<Long> seen, float x, float z) {
        int reach = (int) (SIGHT * .75f / CELL), cx = (int) Math.floor(x / CELL), cz = (int) Math.floor(z / CELL);
        for (int i = -reach; i <= reach; i++)
            for (int k = -reach; k <= reach; k++)
                if (i * i + k * k <= reach * reach && seen.contains(cell(cx + i, cz + k))) return true;
        return false;
    }

    public static long cell(int cx, int cz) { return (long) cx << 32 | cz & 0xffffffffL; }
    public static int cellX(long cell) { return (int) (cell >> 32); }
    public static int cellZ(long cell) { return (int) cell; }
}
