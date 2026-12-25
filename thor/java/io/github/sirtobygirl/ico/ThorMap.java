package io.github.sirtobygirl.ico;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The castle as far as the player has walked it. Each room is drawn from what the running game holds and kept in the app's own
 * folder, so the rooms already seen can lie around the one the player is in; the game has a table of where each belongs.
 * Pictures are drawn off the UI thread.
 */
public final class ThorMap {
    private static final int MAGIC = 0x49434f31;
    private static final int FINE = 1500, COARSE = 420;
    private static final float LEVEL = 90, DOOR_REACH = 3500;
    private static final long DOOR_MS = 8000;

    /** A room as the panel needs it. Fields change on the UI thread only. */
    public static final class Place {
        public final String name;
        public final Set<Long> seen = new HashSet<>();
        /** Turn, x, y, z in the castle; null when the game has none for it. */
        public float[] at;
        public ThorRoom.Picture picture;
        float[] plan;
        /** Its place was found by walking through a door, which is exact; the game's table is only near. */
        boolean joined;
        boolean changed, drawing, again;

        Place(String name) { this.name = name; }

        /** Room to castle, x and z. The table's turns are right the other way round. */
        public float castleX(float x, float z) { return at == null ? x : (float) (Math.cos(at[0]) * x - Math.sin(at[0]) * z) + at[1]; }
        public float castleZ(float x, float z) { return at == null ? z : (float) (Math.sin(at[0]) * x + Math.cos(at[0]) * z) + at[3]; }
    }

    private final File folder;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Map<String, Place> places = new HashMap<>();
    private final Runnable changed;
    private Place here;
    private int planNumber = -1;
    private float lastX, lastZ; // the boy's in the castle
    private long lastSeen;

    public ThorMap(File directory, Runnable changed) {
        folder = new File(directory, "thor-map");
        this.changed = changed;
        worker.execute(this::load);
    }

    public Place here() { return here; }
    public Iterable<Place> all() { return places.values(); }

    /** The stage's short name, "st09a" of "st09a (WINDMILL)". */
    private static String key(String room) {
        int end = room.indexOf(' ');
        return end < 0 ? room : room.substring(0, end);
    }

    /** Called with every look at the game while the boy is there. */
    public void follow(ThorState state, String roomName) {
        String name = key(roomName);
        if (name.isEmpty()) return;
        if (here == null || !here.name.equals(name)) {
            if (here != null) draw(here, here.picture == null ? state.y : here.picture.level()); // coarse again
            here = places.computeIfAbsent(name, Place::new);
            if (here.at == null) here.at = ThorNative.place(state.stage);
            join(state);
            planNumber = -1;
        }
        lastX = here.castleX(state.x, state.z);
        lastZ = here.castleZ(state.x, state.z);
        lastSeen = SystemClock.uptimeMillis();
        boolean redraw = false;
        if (state.plan != planNumber) {
            float[] plan = ThorNative.plan();
            if (plan != null) {
                planNumber = state.plan;
                here.plan = plan;
                here.changed = redraw = true;
            }
        }
        if (here.seen.add(ThorRoom.cell((int) Math.floor(state.x / ThorRoom.CELL), (int) Math.floor(state.z / ThorRoom.CELL))))
            here.changed = redraw = true;
        if (here.picture == null || Math.abs(here.picture.level() - state.y) > LEVEL) redraw = true;
        if (redraw) draw(here, state.y);
    }

    /** Through a door the boy comes out where he went in: that puts the new room exactly against the old one. */
    private void join(ThorState state) {
        if (here.at == null || here.joined || lastSeen == 0 || SystemClock.uptimeMillis() - lastSeen > DOOR_MS) return;
        float dx = lastX - here.castleX(state.x, state.z), dz = lastZ - here.castleZ(state.x, state.z);
        if (Math.hypot(dx, dz) > DOOR_REACH) return; // not a door: a save was loaded, or a lift taken
        here.at[1] += dx;
        here.at[3] += dz;
        here.joined = here.changed = true;
    }

    private void draw(Place place, float level) {
        if (place.plan == null) return;
        if (place.drawing) {
            place.again = true;
            return;
        }
        place.drawing = true;
        boolean fine = place == here;
        float[] plan = place.plan;
        Set<Long> seen = new HashSet<>(place.seen);
        worker.execute(() -> {
            ThorRoom.Picture picture = new ThorRoom(plan).draw(seen, level, fine ? FINE : COARSE, fine ? .35f : .12f);
            ui.post(() -> {
                place.drawing = false;
                place.picture = picture;
                changed.run();
                if (place.again) {
                    place.again = false;
                    draw(place, level);
                }
            });
        });
    }

    // ---- kept between games: the room's plan and where the player went, never leaving the device

    public void save() {
        for (Place place : places.values()) {
            if (!place.changed || place.plan == null) continue;
            place.changed = false;
            float[] plan = place.plan, at = place.at;
            float level = place.picture == null ? 0 : place.picture.level();
            boolean joined = place.joined;
            Set<Long> seen = new HashSet<>(place.seen);
            worker.execute(() -> {
                File file = new File(folder, place.name + ".room"), next = new File(file.getPath() + ".new");
                folder.mkdirs();
                try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(next)))) {
                    out.writeInt(MAGIC);
                    out.writeFloat(level);
                    floats(out, at == null ? new float[0] : at);
                    out.writeBoolean(joined);
                    floats(out, plan);
                    out.writeInt(seen.size());
                    for (long cell : seen) out.writeLong(cell);
                } catch (IOException failed) {
                    Log.w("IcoThor", "map of " + place.name + " not saved", failed);
                    return;
                }
                if (!next.renameTo(file)) Log.w("IcoThor", "map of " + place.name + " not swapped in");
            });
        }
    }

    private void load() {
        File[] files = folder.listFiles((directory, name) -> name.endsWith(".room"));
        if (files == null) return;
        for (File file : files) {
            Place place = new Place(file.getName().substring(0, file.getName().length() - 5));
            float level;
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
                if (in.readInt() != MAGIC) continue;
                level = in.readFloat();
                float[] at = floats(in);
                place.at = at.length == 4 ? at : null;
                place.joined = in.readBoolean();
                place.plan = floats(in);
                for (int i = Math.min(in.readInt(), 100000); i > 0; i--) place.seen.add(in.readLong());
            } catch (IOException cutShort) {
                continue;
            }
            place.picture = new ThorRoom(place.plan).draw(place.seen, level, COARSE, .12f);
            ui.post(() -> {
                Place known = places.putIfAbsent(place.name, place);
                if (known != null) known.seen.addAll(place.seen); // the game was quicker
                changed.run();
            });
        }
    }

    private static void floats(DataOutputStream out, float[] values) throws IOException {
        out.writeInt(values.length);
        for (float value : values) out.writeFloat(value);
    }

    private static float[] floats(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > 4000000) throw new IOException("not a plan");
        float[] values = new float[n];
        for (int i = 0; i < n; i++) values[i] = in.readFloat();
        return values;
    }
}
