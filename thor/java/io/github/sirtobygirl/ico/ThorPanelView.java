package io.github.sirtobygirl.ico;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.text.format.DateUtils;
import android.view.MotionEvent;
import android.view.View;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The lower screen: where Yorda is, the castle as far as it has been walked, save states and settings. Laid out in 1240 x 1080
 * units (the Thor's lower screen) and fitted to whatever display it is on. All shapes are drawn here.
 */
@SuppressLint("ViewConstructor")
public final class ThorPanelView extends View {
    /** What the panel can ask of the app. Calls come on the UI thread. */
    public interface Game {
        /** Holds or lets go of pad buttons (ICO_PAD_* bits). */
        void button(int bits, boolean down);
        List<Setting> settings();
        /** The four save states as ThorNative.states gives them. */
        String states();
        void saveState(int slot);
        void loadState(int slot);
        /** Kind, x, y, z, label of each thing in the room, one after the other. */
        float[] marks();
        ThorMap map();
        /** Playing together over the internet, or null where no server is set. */
        ThorTogether together();
        String server();
        /** Others in this room. */
        ThorGhosts ghosts();
        /** Whether a picture can take the panel's place, and doing so; or the panel is to stay, where a touch only brought it up. */
        boolean canHide();
        void hide();
        void keep();
        /** A line for the foot of the settings page. */
        String about();
    }

    /** One row of the settings page. */
    public interface Setting {
        String name();
        String value();
        void step(int direction);
        /** A row to press instead of one to change. */
        default boolean action() { return false; }
        /** Left out of the page when it has nothing to say. */
        default boolean there() { return true; }
    }

    public static final int R2 = 0x0002, R1 = 0x0008, START = 0x0800, SELECT = 0x0100;

    private static final int BLACK = ThorTheme.BACK, CELL = ThorTheme.CELL, EDGE = ThorTheme.EDGE, STONE = ThorTheme.ACCENT, PALE = ThorTheme.TEXT,
            DIM = ThorTheme.DIM, OFF = ThorTheme.OFF, RED = ThorTheme.WARN;
    private static final float W = 1240, H = 1080, TOP = 128, FOOT = 962, ACTIONS = 812;
    private static final int MAP = 0, STATES = 1, TOGETHER = 2, SETTINGS = 3;
    private static final String[] TABS = {"MAP", "SAVE STATES", "CO-OP", "SETTINGS"};
    private static final int ROWS = 8;
    // The game's own numbers for its things.
    private static final int SHADOW = 4, TORCH = 10, WEAPON = 14, COUCH = 16, CRATE = 17, BOMB = 19, CHAIN = 21, LEVER = 22,
            LEVER3 = 23, WALL_LEVER = 24, WALL_LEVER2 = 25, PORTAL = 33;

    private record Spot(RectF area, Runnable down, Runnable up) {}

    private final Game game;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Matrix turn = new Matrix();
    private final RectF box = new RectF();
    private final List<Spot> spots = new ArrayList<>();
    private final Spot[] held = new Spot[32];
    private final Map<String, Bitmap> pictures = new HashMap<>();
    private final Shader glow = new RadialGradient(0, 0, 1, new int[] {0xe0ffffff, 0x50f4f8ff, 0x00f4f8ff}, null, Shader.TileMode.CLAMP);
    private ThorState state;
    private String room = "";
    private float[] marks = {};
    private String typed; // the code so far, null while none is asked for
    private String together = ""; // as last drawn
    private int page = MAP, settingsTop, askedSlot = -1;
    private float scale = 1, left, top;
    private float zoom = .18f, panX, panY; // units to a game unit, and the map moved off the boy
    private int mapFinger = -1, mapFinger2 = -1;
    private float lastX, lastY, lastSpan;

    public ThorPanelView(Context context, Game game) {
        super(context);
        this.game = game;
        setBackgroundColor(BLACK);
    }

    /** A new look at the game. Draws only when something on the page moved. */
    public void show(ThorState next, String roomName) {
        boolean same = state != null && state.playing == next.playing && state.girl == next.girl && state.weapon == next.weapon
                && state.stage == next.stage && state.seconds == next.seconds && state.shadows == next.shadows && state.paused == next.paused
                && (page != MAP || Math.abs(state.x - next.x) + Math.abs(state.z - next.z) < 1 && Math.abs(state.girlX - next.girlX)
                        + Math.abs(state.girlZ - next.girlZ) < 1 && Math.abs(state.faceX - next.faceX) < .01f && next.shadows == 0 && game.ghosts().others().isEmpty());
        String now = page == TOGETHER ? togetherWords() : "";
        if (same && state != next && now.equals(together)) return;
        together = now;
        state = next;
        room = roomName;
        marks = next.playing && page == MAP ? game.marks() : new float[0];
        invalidate();
    }

    /** "st09a (WINDMILL)" as people write it. */
    public static String roomWords(String name) {
        int from = name.indexOf('('), to = name.lastIndexOf(')');
        if (from < 0 || to < from) return "";
        StringBuilder out = new StringBuilder();
        for (String word : name.substring(from + 1, to).trim().toLowerCase(Locale.ROOT).split("[\\s_]+")) {
            if (word.isEmpty()) continue;
            if (out.length() > 0) out.append(' ');
            out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return out.toString();
    }

    /** Whether the page is one to stay on, also where a touch only brings the panel up for a while. */
    public boolean busy() {
        if (page != TOGETHER) return false;
        ThorTogether now = game.together();
        return typed != null || now.on() && now.step() != ThorTogether.Step.PLAYING || now.justEnded();
    }

    /** Lets go of everything, for when the game leaves the foreground. */
    public void release() {
        for (int i = 0; i < held.length; i++) let(i);
        mapFinger = mapFinger2 = -1;
    }

    // ---- Drawing

    @Override protected void onDraw(Canvas canvas) {
        spots.clear();
        scale = Math.min(getWidth() / W, getHeight() / H);
        left = (getWidth() - W * scale) / 2;
        top = (getHeight() - H * scale) / 2;
        canvas.save();
        canvas.translate(left, top);
        canvas.scale(scale, scale);
        if (page == SETTINGS) {
            drawSettings(canvas);
        } else if (page == STATES) {
            drawStates(canvas);
        } else if (page == TOGETHER) {
            drawTogether(canvas);
        } else if (state == null || !state.playing) {
            paint.setLetterSpacing(.5f);
            text(canvas, "ICO", W / 2 + 14, 540, 84, OFF, Paint.Align.CENTER);
            paint.setLetterSpacing(0);
        } else {
            drawMap(canvas);
            drawHead(canvas);
            drawActions(canvas);
        }
        drawTabs(canvas);
        canvas.restore();
    }

    private void drawHead(Canvas canvas) {
        text(canvas, roomWords(room), 40, 62, 46, PALE, Paint.Align.LEFT);
        text(canvas, String.format(Locale.ROOT, "%d:%02d:%02d", state.seconds / 3600, state.seconds / 60 % 60, state.seconds % 60),
                40, 106, 28, DIM, Paint.Align.LEFT);
        String words;
        int colour = STONE;
        float away = (float) Math.hypot(state.girlX - state.x, state.girlZ - state.z);
        switch (state.girl) {
            case ThorState.GIRL_HELD -> words = "Hand in hand";
            case ThorState.GIRL_TAKEN -> {
                words = "They have taken Yorda";
                colour = RED;
            }
            case ThorState.GIRL_HERE -> words = away < 500 ? "Yorda is beside you" : "Yorda waits, " + Math.round(away / 100) + " m away";
            default -> {
                words = "Yorda is not here";
                colour = DIM;
            }
        }
        text(canvas, words, W - 40, 62, 36, colour, Paint.Align.RIGHT);
        String second = state.shadows > 0 && nearShadows() > 0 ? "Shadows are here" : "";
        text(canvas, second, W - 40, 106, 28, RED, Paint.Align.RIGHT);
    }

    /** The game keeps its Shadows far outside the room until they come. */
    private int nearShadows() {
        int n = 0;
        for (int i = 0; i + 4 < marks.length; i += 5)
            if (marks[i] == SHADOW && Math.abs(marks[i + 1]) < 50000 && Math.abs(marks[i + 3]) < 50000) n++;
        return n;
    }

    // The castle as the game lays it out; the boy in the middle.
    private float mapX(ThorMap.Place place, float x, float z) {
        return W / 2 + panX + (place.castleX(x, z) - game.map().here().castleX(state.x, state.z)) * zoom;
    }
    private float mapY(ThorMap.Place place, float x, float z) {
        return (TOP + ACTIONS) / 2 + panY + (place.castleZ(x, z) - game.map().here().castleZ(state.x, state.z)) * zoom;
    }

    private void drawMap(Canvas canvas) {
        ThorMap.Place here = game.map().here();
        if (here == null) return;
        canvas.save();
        canvas.clipRect(0, TOP, W, ACTIONS - 12);
        for (ThorMap.Place place : game.map().all()) if (place != here && place.at != null && here.at != null) drawRoom(canvas, place, 90);
        drawRoom(canvas, here, 255);
        for (int i = 0; i + 4 < marks.length; i += 5) {
            float x = marks[i + 1], z = marks[i + 3];
            int kind = (int) marks[i];
            if (x == 0 && z == 0 || Math.abs(x) > 50000 || Math.abs(z) > 50000) continue;
            if (kind != SHADOW && kind != PORTAL && !ThorRoom.near(here.seen, x, z)) continue;
            if (kind == WEAPON && Math.hypot(x - state.x, z - state.z) < 120) continue; // in his hand
            drawMark(canvas, kind, mapX(here, x, z), mapY(here, x, z));
        }
        for (ThorGhosts.Other other : game.ghosts().others().values()) {
            if (!other.seen) continue;
            float x = mapX(here, other.x, other.z), y = mapY(here, other.x, other.z);
            if (other.girl) dot(canvas, mapX(here, other.girlX, other.girlZ), mapY(here, other.girlX, other.girlZ), 6, other.here ? 0xb0ffffff : 0x60ffffff);
            dot(canvas, x, y, 11, other.here ? 0xd07fb4e0 : 0x707fb4e0);
            paint.setTypeface(ThorTheme.FACE);
            paint.setTextSize(24);
            paint.setTextScaleX(ThorTheme.SLIM);
            float wide = paint.measureText(other.name) + 20;
            fill(canvas, x - wide / 2, y - 48, wide, 32, 8, 0xb0000000);
            text(canvas, other.name, x, y - 24, 24, other.here ? 0xffa9cdea : 0xb0a9cdea, Paint.Align.CENTER);
        }
        if (state.girl != ThorState.GIRL_AWAY) {
            float x = Math.max(30, Math.min(W - 30, mapX(here, state.girlX, state.girlZ)));
            float y = Math.max(TOP + 30, Math.min(ACTIONS - 42, mapY(here, state.girlX, state.girlZ)));
            canvas.save();
            canvas.translate(x, y);
            canvas.scale(34, 34);
            paint.setShader(glow);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(BLACK);
            canvas.drawCircle(0, 0, 1, paint);
            paint.setShader(null);
            canvas.restore();
            dot(canvas, x, y, 9, state.girl == ThorState.GIRL_TAKEN ? RED : 0xffffffff);
        }
        // Ico, pointing where he looks.
        double angle = Math.atan2(here.castleX(state.faceX, state.faceZ) - here.castleX(0, 0),
                -(here.castleZ(state.faceX, state.faceZ) - here.castleZ(0, 0)));
        canvas.save();
        canvas.translate(mapX(here, state.x, state.z), mapY(here, state.x, state.z));
        canvas.rotate((float) Math.toDegrees(angle));
        path.rewind();
        path.moveTo(0, -24);
        path.lineTo(16, 16);
        path.lineTo(0, 8);
        path.lineTo(-16, 16);
        path.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xffb3472c);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3);
        paint.setColor(PALE);
        canvas.drawPath(path, paint);
        canvas.restore();
        canvas.restore();
        button(canvas, W - 100, TOP + 10, 80, 80, "+", false, () -> zoomBy(1.4f), null);
        button(canvas, W - 100, TOP + 100, 80, 80, "\u2212", false, () -> zoomBy(1 / 1.4f), null);
        if (panX != 0 || panY != 0) button(canvas, W - 100, TOP + 190, 80, 80, "\u25ce", false, () -> {
            panX = panY = 0;
            invalidate();
        }, null);
    }

    private void drawRoom(Canvas canvas, ThorMap.Place place, int strength) {
        ThorRoom.Picture picture = place.picture;
        if (picture == null) return;
        float degrees = place.at == null ? 0 : (float) Math.toDegrees(place.at[0]);
        turn.reset();
        turn.postScale(zoom / picture.scale(), zoom / picture.scale());
        turn.postRotate(degrees);
        turn.postTranslate(mapX(place, picture.left(), picture.top()), mapY(place, picture.left(), picture.top()));
        paint.setFilterBitmap(true);
        paint.setAlpha(strength);
        canvas.drawBitmap(picture.bitmap(), turn, paint);
        paint.setAlpha(255);
    }

    private void drawMark(Canvas canvas, int kind, float x, float y) {
        if (x < -20 || x > W + 20 || y < TOP - 20 || y > ACTIONS) return;
        switch (kind) {
            case SHADOW -> {
                dot(canvas, x, y, 17, 0x90000000);
                dot(canvas, x, y, 11, 0xff14101a);
                ring(canvas, x, y, 13, 3, RED);
            }
            case PORTAL -> {
                dot(canvas, x, y, 20, 0xa0000000);
                ring(canvas, x, y, 20, 3, 0xff6b4a7a);
            }
            case COUCH -> {
                fill(canvas, x - 17, y - 11, 34, 22, 6, 0xff2b3a34);
                line(canvas, x - 17, y - 11, 34, 22, 6, 0xffbfe5d2);
                dot(canvas, x, y, 4, 0xffbfe5d2);
            }
            case CRATE -> {
                fill(canvas, x - 11, y - 11, 22, 22, 2, 0xff7a5a36);
                line(canvas, x - 11, y - 11, 22, 22, 2, 0xff2b1f10);
            }
            case BOMB -> {
                dot(canvas, x, y, 10, 0xff5c2c1c);
                ring(canvas, x, y, 10, 3, 0xffe59a4a);
            }
            case TORCH -> dot(canvas, x, y, 7, 0xffffb347);
            case WEAPON -> {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(5);
                paint.setColor(0xff2a2118);
                canvas.drawLine(x - 11, y + 11, x + 11, y - 11, paint);
                paint.setStrokeWidth(2.5f);
                paint.setColor(0xffffe2a8);
                canvas.drawLine(x - 11, y + 11, x + 11, y - 11, paint);
            }
            case CHAIN -> {
                ring(canvas, x, y - 5, 6, 3, 0xff3f4a50);
                ring(canvas, x, y + 5, 6, 3, 0xff3f4a50);
            }
            case LEVER, LEVER3, WALL_LEVER, WALL_LEVER2 -> {
                fill(canvas, x - 10, y + 3, 20, 9, 3, 0xff3a4b55);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(4);
                paint.setColor(0xff3a4b55);
                canvas.drawLine(x, y + 5, x + 9, y - 12, paint);
                dot(canvas, x + 9, y - 12, 5, 0xff8fd0e8);
            }
            default -> { }
        }
    }

    private void drawActions(Canvas canvas) {
        hold(canvas, 30, "CALL YORDA", R1);
        hold(canvas, 328, "LOOK CLOSER", R2);
        button(canvas, 626, ACTIONS, 286, 128, "SAVE STATES", false, () -> page(STATES), null);
        hold(canvas, 924, "PAUSE", START);
    }

    private void hold(Canvas canvas, float x, String name, int bit) {
        button(canvas, x, ACTIONS, 286, 128, name, false, () -> game.button(bit, true), () -> game.button(bit, false));
    }

    private void drawStates(Canvas canvas) {
        text(canvas, "SAVE STATES", 40, 78, 40, STONE, Paint.Align.LEFT);
        text(canvas, "The moment itself, beside the couches' own saves", W - 40, 78, 26, DIM, Paint.Align.RIGHT);
        String[] lines = game.states().split("\n");
        for (int slot = 0; slot < 4; slot++) {
            float y = 112 + slot * 205;
            String[] part = slot < lines.length ? lines[slot].split("\t", -1) : new String[0];
            boolean there = part.length >= 5 && !part[0].equals("0"), good = there && part[0].equals("2");
            fill(canvas, 30, y, 1180, 192, 10, CELL);
            box.set(44, y + 14, 44 + 292, y + 178);
            Bitmap picture = there ? picture(part[4], part[3]) : null;
            if (picture != null) {
                paint.setAlpha(255);
                canvas.drawBitmap(picture, null, box, paint);
            } else line(canvas, box.left, box.top, box.width(), box.height(), 4, EDGE);
            int at = slot + 1;
            if (there) {
                int seconds = Integer.parseInt(part[2]);
                text(canvas, roomWords(part[1]), 366, y + 62, 40, PALE, Paint.Align.LEFT);
                text(canvas, String.format(Locale.ROOT, "%d:%02d:%02d played", seconds / 3600, seconds / 60 % 60, seconds % 60), 366, y + 106,
                        28, DIM, Paint.Align.LEFT);
                text(canvas, String.valueOf(DateUtils.getRelativeTimeSpanString(Long.parseLong(part[3]) * 1000)), 366, y + 146, 28, DIM,
                        Paint.Align.LEFT);
            } else text(canvas, "Empty", 366, y + 106, 34, DIM, Paint.Align.LEFT);
            boolean asked = askedSlot == slot;
            boolean shared = game.together() != null && game.together().on(); // a moment of the past would be only one player's
            button(canvas, 790, y + 30, 195, 132, "LOAD", !good || shared, () -> {
                askedSlot = -1;
                game.loadState(at);
                page(MAP);
            }, null);
            button(canvas, 1000, y + 30, 195, 132, asked ? "REPLACE?" : "SAVE", state == null || !state.playing || shared, () -> {
                if (there && !asked) {
                    askedSlot = slot(at);
                    invalidate();
                    return;
                }
                askedSlot = -1;
                game.saveState(at);
                page(MAP);
            }, null);
        }
    }

    private static int slot(int at) { return at - 1; }

    private Bitmap picture(String file, String when) {
        String key = file + when;
        if (!pictures.containsKey(key)) {
            Bitmap read = file.isEmpty() ? null : BitmapFactory.decodeFile(file);
            if (read == null) return null; // it is written a moment after the state
            pictures.put(key, read);
        }
        return pictures.get(key);
    }

    private void drawSettings(Canvas canvas) {
        text(canvas, "SETTINGS", 40, 78, 40, STONE, Paint.Align.LEFT);
        List<Setting> rows = new ArrayList<>();
        for (Setting row : game.settings()) if (row.there()) rows.add(row);
        rows = ThorFamily.sorted(rows);
        int last = Math.max(0, rows.size() - ROWS);
        settingsTop = Math.min(settingsTop, last);
        for (int i = 0; i < Math.min(ROWS, rows.size()); i++) {
            Setting row = rows.get(settingsTop + i);
            float y = 112 + i * 98;
            fill(canvas, 30, y, 1080, 88, 10, CELL);
            String help = ThorFamily.help(row.name());
            text(canvas, row.name(), 60, y + (help.isEmpty() ? 56 : 42), 34, PALE, Paint.Align.LEFT);
            if (!help.isEmpty()) left(canvas, help, 60, y + 73, 23, 540, DIM);
            if (row.action()) {
                button(canvas, 620, y + 6, 480, 76, row.value(), false, () -> step(row, 1), null);
                continue;
            }
            button(canvas, 620, y + 6, 90, 76, "\u25c0", false, () -> step(row, -1), null);
            fit(canvas, row.value(), 865, y + 56, 32, 290, STONE);
            button(canvas, 1010, y + 6, 90, 76, "\u25b6", false, () -> step(row, 1), null);
        }
        if (last > 0) {
            button(canvas, 1130, 112, 90, 180, "\u25b2", settingsTop == 0, () -> scroll(-ROWS / 2), null);
            button(canvas, 1130, 710, 90, 180, "\u25bc", settingsTop == last, () -> scroll(ROWS / 2), null);
        }
        fit(canvas, game.about(), W / 2, 934, 24, 1180, DIM);
    }

    /** What the page would show, to draw it only when that changes. */
    private String togetherWords() {
        ThorTogether now = game.together();
        return now == null ? "" : now.step() + now.code() + now.trouble() + now.percent() + now.late();
    }

    private void drawTogether(Canvas canvas) {
        ThorTogether now = game.together();
        text(canvas, "TWO PLAYERS, ONLINE", 40, 78, 40, STONE, Paint.Align.LEFT);
        switch (now.step()) {
            case OFF, FAILED -> {
                if (typed != null) {
                    drawCode(canvas, now);
                    return;
                }
                if (now.step() == ThorTogether.Step.FAILED) fit(canvas, now.trouble(), W / 2, 190, 36, 1160, RED);
                boolean here = state != null && state.playing;
                button(canvas, 170, 270, 900, 150, "HOST A GAME: YOU ARE ICO", !here, () -> {
                    now.host(game.server());
                    invalidate();
                }, null);
                button(canvas, 170, 450, 900, 150, "JOIN A GAME: YOU ARE YORDA", false, () -> {
                    typed = "";
                    invalidate();
                }, null);
                text(canvas, here ? "Hosting begins where you are now." : "To host, start or load your game first.", W / 2, 680, 32, DIM, Paint.Align.CENTER);
                text(canvas, "To join, save your own game first: it ends then. Your saves stay as they are.", W / 2, 730, 32, DIM, Paint.Align.CENTER);
                text(canvas, "Both need this version of the app and the same disc.", W / 2, 780, 32, DIM, Paint.Align.CENTER);
            }
            case ASKING -> text(canvas, now.hosting() ? "Asking the server\u2026" : "Looking for the game\u2026", W / 2, 440, 44, PALE, Paint.Align.CENTER);
            case WAITING -> {
                text(canvas, "Tell the other player this code", W / 2, 250, 36, DIM, Paint.Align.CENTER);
                text(canvas, String.join(" ", now.code().split("")), W / 2, 420, 130, PALE, Paint.Align.CENTER);
                text(canvas, "Play on until they are here.", W / 2, 540, 34, DIM, Paint.Align.CENTER);
            }
            case STARTING -> {
                text(canvas, now.hosting() ? "Your game goes to the other player" : "The other player's game comes over", W / 2, 390, 44, PALE, Paint.Align.CENTER);
                fill(canvas, 270, 450, 700, 16, 8, CELL);
                fill(canvas, 270, 450, 7 * now.percent(), 16, 8, STONE);
            }
            case PLAYING -> {
                text(canvas, now.hosting() ? "You are Ico" : "You are Yorda", W / 2, 330, 56, PALE, Paint.Align.CENTER);
                text(canvas, now.late() ? "Waiting for the other player\u2026" : "The other player is here", W / 2, 400, 36, now.late() ? RED : DIM, Paint.Align.CENTER);
                text(canvas, "What you press takes " + now.delay() + " ms", W / 2, 460, 30, DIM, Paint.Align.CENTER);
            }
        }
        if (now.on()) button(canvas, 420, 780, 400, 120, "LEAVE", false, () -> {
            now.leave();
            invalidate();
        }, null);
    }

    private void drawCode(Canvas canvas, ThorTogether now) {
        for (int i = 0; i < ThorTogether.CODE; i++) {
            float x = 230 + i * 134;
            fill(canvas, x, 130, 114, 130, 10, CELL);
            line(canvas, x, 130, 114, 130, 10, i == typed.length() ? STONE : EDGE);
            if (i < typed.length()) text(canvas, typed.substring(i, i + 1), x + 57, 218, 76, PALE, Paint.Align.CENTER);
        }
        boolean whole = typed.length() == ThorTogether.CODE;
        for (int i = 0; i < ThorTogether.LETTERS.length(); i++) {
            String letter = ThorTogether.LETTERS.substring(i, i + 1);
            button(canvas, 35 + i % 10 * 118, 300 + i / 10 * 150, 108, 136, letter, whole, () -> {
                typed += letter;
                invalidate();
            }, null);
        }
        button(canvas, 35, 790, 360, 130, "BACK", false, () -> {
            typed = typed.isEmpty() ? null : typed.substring(0, typed.length() - 1);
            invalidate();
        }, null);
        button(canvas, 425, 790, 770, 130, "JOIN", !whole, () -> {
            now.join(game.server(), typed);
            typed = null;
            invalidate();
        }, null);
    }

    private void drawTabs(Canvas canvas) {
        boolean online = game.together() != null;
        float width = W / (online ? TABS.length : TABS.length - 1), x = 0;
        for (int tab = 0; tab < TABS.length; tab++) {
            if (tab == TOGETHER && !online) continue;
            int to = tab;
            boolean hides = page == tab && game.canHide();
            if (page == tab) fill(canvas, x + 50, FOOT + 4, width - 100, 4, 2, STONE);
            text(canvas, hides ? "HIDE" : TABS[tab], x + width / 2, FOOT + 74, 34, page == tab ? STONE : DIM, Paint.Align.CENTER);
            spots.add(new Spot(new RectF(x, FOOT, x + width, H), () -> {
                if (hides) {
                    game.hide();
                    return;
                }
                game.keep(); // a tab that is asked for stays up
                page(to);
            }, null));
            x += width;
        }
    }

    private void page(int to) {
        page = to;
        askedSlot = -1;
        typed = null;
        invalidate();
    }

    private void button(Canvas canvas, float x, float y, float w, float h, String name, boolean off, Runnable down, Runnable up) {
        RectF area = new RectF(x, y, x + w, y + h);
        boolean pressed = false;
        for (Spot spot : held) pressed |= spot != null && spot.area.equals(area);
        fill(canvas, x, y, w, h, ThorTheme.ROUND, pressed ? ThorTheme.PRESSED : 0xf0000000 | CELL & 0xffffff);
        line(canvas, x, y, w, h, ThorTheme.ROUND, pressed ? STONE : EDGE);
        fit(canvas, name, x + w / 2, y + h / 2 + 11, name.length() < 3 ? 38 : 28, w - 20, off ? OFF : PALE);
        if (!off) spots.add(new Spot(area, down, up));
    }

    private void fill(Canvas canvas, float x, float y, float w, float h, float round, int colour) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(colour);
        box.set(x, y, x + w, y + h);
        canvas.drawRoundRect(box, round, round, paint);
    }

    private void line(Canvas canvas, float x, float y, float w, float h, float round, int colour) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2);
        paint.setColor(colour);
        box.set(x, y, x + w, y + h);
        canvas.drawRoundRect(box, round, round, paint);
    }

    private void dot(Canvas canvas, float x, float y, float radius, int colour) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(colour);
        canvas.drawCircle(x, y, radius, paint);
    }

    private void ring(Canvas canvas, float x, float y, float radius, float width, int colour) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
        paint.setColor(colour);
        canvas.drawCircle(x, y, radius, paint);
    }

    private void text(Canvas canvas, String words, float x, float y, float size, int colour, Paint.Align align) {
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(ThorTheme.FACE);
        paint.setTextSize(size);
        paint.setTextScaleX(ThorTheme.SLIM);
        paint.setTextAlign(align);
        paint.setColor(colour);
        canvas.drawText(words, x, y, paint);
    }

    private void fit(Canvas canvas, String words, float x, float y, float size, float width, int colour) {
        paint.setTypeface(ThorTheme.FACE);
        paint.setTextSize(size);
        paint.setTextScaleX(ThorTheme.SLIM);
        float needs = paint.measureText(words);
        text(canvas, words, x, y, needs > width ? size * width / needs : size, colour, Paint.Align.CENTER);
    }

    private void left(Canvas canvas, String words, float x, float y, float size, float width, int colour) {
        paint.setTypeface(ThorTheme.FACE);
        paint.setTextSize(size);
        paint.setTextScaleX(ThorTheme.SLIM);
        float needs = paint.measureText(words);
        text(canvas, words, x, y, needs > width ? size * width / needs : size, colour, Paint.Align.LEFT);
    }

    // ---- Touch

    private void step(Setting row, int direction) {
        row.step(direction);
        invalidate();
        postDelayed(this::invalidate, 150); // the game answers on its next tick
    }

    private void scroll(int by) {
        settingsTop = Math.max(0, settingsTop + by);
        invalidate();
    }

    private void zoomBy(float by) {
        float next = Math.max(.012f, Math.min(.6f, zoom * by));
        panX *= next / zoom;
        panY *= next / zoom;
        zoom = next;
        invalidate();
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent event) {
        int at = event.getActionIndex(), id = event.getPointerId(at);
        float x = (event.getX(at) - left) / scale, y = (event.getY(at) - top) / scale;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (id >= held.length) return true;
                for (Spot spot : spots) {
                    if (!spot.area.contains(x, y)) continue;
                    held[id] = spot;
                    spot.down.run();
                    invalidate();
                    return true;
                }
                if (page == MAP && y > TOP && y < ACTIONS) {
                    if (mapFinger < 0) mapFinger = id;
                    else if (mapFinger2 < 0) mapFinger2 = id;
                    lastSpan = 0;
                    lastX = Float.NaN;
                }
            }
            case MotionEvent.ACTION_MOVE -> dragMap(event);
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                let(id);
                if (id == mapFinger) {
                    mapFinger = mapFinger2;
                    mapFinger2 = -1;
                } else if (id == mapFinger2) mapFinger2 = -1;
                lastSpan = 0;
                lastX = Float.NaN;
            }
            case MotionEvent.ACTION_CANCEL -> release();
            default -> { }
        }
        return true;
    }

    private void let(int id) {
        if (id >= held.length || held[id] == null) return;
        Spot spot = held[id];
        held[id] = null;
        if (spot.up != null) spot.up.run();
        invalidate();
    }

    private void dragMap(MotionEvent event) {
        int one = mapFinger < 0 ? -1 : event.findPointerIndex(mapFinger);
        if (one < 0) return;
        int two = mapFinger2 < 0 ? -1 : event.findPointerIndex(mapFinger2);
        float x = event.getX(one) / scale, y = event.getY(one) / scale;
        if (two >= 0) {
            float x2 = event.getX(two) / scale, y2 = event.getY(two) / scale;
            float span = (float) Math.hypot(x - x2, y - y2);
            if (lastSpan > 1 && span > 1) zoomBy(span / lastSpan);
            lastSpan = span;
            x = (x + x2) / 2;
            y = (y + y2) / 2;
        }
        if (!Float.isNaN(lastX)) {
            panX += x - lastX;
            panY += y - lastY;
            invalidate();
        }
        lastX = x;
        lastY = y;
    }
}
