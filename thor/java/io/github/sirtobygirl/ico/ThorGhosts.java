package io.github.sirtobygirl.ico;

import android.content.SharedPreferences;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Others in the same room (thor/server/PROTOCOL.md): tells the server where this player walks, five times a second, and the
 * game's picture and the map where the others do. Nobody is seen, nor sees anyone, in a scene, a menu or a game together.
 */
public final class ThorGhosts {
    /** Someone else. */
    public static final class Other {
        public final String name;
        public final boolean here; // now, not a walk of earlier
        /** Where they are drawn just now, once two moves have come. */
        public volatile float x, y, z, girlX, girlY, girlZ;
        public volatile boolean seen, girl;
        private final float[][] at = new float[2][8]; // x y z, turn, speed, Yorda's x y z: the last two moves
        private long came;
        private float turn, speed;
        private int moves;

        Other(String name, boolean here) {
            this.name = name;
            this.here = here;
        }

        private synchronized void move(float[] next, boolean withGirl) {
            boolean jump = moves > 0 && Math.hypot(next[0] - at[1][0], next[2] - at[1][2]) > 1500;
            at[0] = moves == 0 || jump ? next : at[1];
            at[1] = next;
            girl = withGirl;
            came = System.nanoTime();
            moves++;
        }

        /** Between the last two moves, so a fifth of a second late and never jerking. */
        private synchronized void advance(long now) {
            if (moves == 0) return;
            float part = Math.min(1, (now - came) / 1e6f / EVERY_MS);
            x = between(0, part);
            y = between(1, part);
            z = between(2, part);
            girlX = between(5, part);
            girlY = between(6, part);
            girlZ = between(7, part);
            double around = Math.IEEEremainder(at[1][3] - at[0][3], 2 * Math.PI);
            turn = (float) (at[0][3] + around * part);
            speed = now - came > 600_000_000L ? 0 : at[1][4]; // whoever stands sends nothing new
            seen = true;
        }

        private float between(int what, float part) { return at[0][what] + (at[1][what] - at[0][what]) * part; }
    }

    /** The setting; while it is missing the player has not been asked, and the server does as it did before there was a choice. */
    static final String NO_SPOILERS = "spoiler-free";
    /** The setting beside it: players who are there now wait as the ghosts do. */
    static final String LIVE_LATE = "live-late";

    private static final int VERSION = 1, HELLO = 1, MOVE = 2, MINE = 3, AWAY = 4, WISH = 5, WELCOME = 1, JOIN = 2, LEAVE = 3, STATE = 4, REFUSED = 5;
    private static final int MOVE_SIZE = 24, KEPT = 40, FIGURE = 12, FIGURES = 8;
    private static final long EVERY_MS = 200, PING_MS = 10000;
    private static final String[] FIRST = {"Quiet", "Pale", "Distant", "Wandering", "Patient", "Lonely", "Swift", "Grey", "Early", "Last",
            "Sleepless", "Gentle", "Forgotten", "Steady", "Windswept", "Restless", "Silent", "Weary", "Golden", "Hidden", "Northern", "Stray",
            "Humble", "Stubborn", "Dusty", "Faithful", "Brave", "Idle", "Moonlit", "Barefoot", "Curious", "Unhurried"};
    private static final String[] SECOND = {"Keeper", "Heron", "Lantern", "Pilgrim", "Falcon", "Stone", "Ember", "Traveller", "Willow", "Lizard",
            "Shepherd", "Arrow", "Cloud", "Reed", "Archer", "Swallow", "River", "Shadow", "Thistle", "Guest", "Bell", "Tortoise", "Harbour",
            "Moth", "Cypress", "Candle", "Wayfarer", "Acorn", "Hawk", "Echo", "Drifter", "Dune"};

    private final SharedPreferences prefs;
    private final Map<Integer, Other> others = new ConcurrentHashMap<>();
    private final byte[] move = new byte[1 + MOVE_SIZE];
    private final float[] figures = new float[FIGURES * FIGURE];
    private final Random random = new Random();
    private volatile Thread thread;
    private volatile ThorLink link;
    private volatile ThorState state;
    private volatile boolean hidden;
    private volatile int online;
    private volatile boolean asks; // this server takes a wish; an older one would hang up
    private int drawn;

    public ThorGhosts(SharedPreferences prefs) { this.prefs = prefs; }

    /** Those in this room, by number. */
    public Map<Integer, Other> others() { return others; }
    /** How many are online, this player too; 0 without a connection. */
    public int online() { return link == null ? 0 : online; }

    public synchronized void start(String server) {
        if (thread != null || server == null || server.isEmpty()) return;
        thread = new Thread(() -> run(server), "thor-ghosts");
        thread.setDaemon(true);
        thread.start();
    }

    public synchronized void stop() {
        if (thread == null) return;
        thread.interrupt();
        thread = null;
        ThorLink old = link;
        link = null;
        if (old != null) old.closeSoon();
        clear();
    }

    /** With every look at the game, on the UI thread: the others moved on and handed to the picture. "together": in a game with another. */
    public void show(ThorState next, boolean together) {
        state = next;
        hidden = together;
        int n = 0;
        long now = System.nanoTime();
        for (Map.Entry<Integer, Other> one : others.entrySet()) {
            Other o = one.getValue();
            o.advance(now);
            if (!o.seen || n == FIGURES || !walking(next)) continue;
            float[] f = {one.getKey(), o.x, o.y, o.z, o.turn, o.speed, o.here ? 1 : .55f, o.girl ? 1 : 0, o.girlX, o.girlY, o.girlZ, 0};
            System.arraycopy(f, 0, figures, n++ * FIGURE, FIGURE);
        }
        if (n > 0 || drawn > 0) ThorNative.ghosts(figures, n);
        drawn = n;
    }

    private boolean walking(ThorState s) { return s != null && s.playing && !s.scene && !s.gameOver && !s.title && !hidden; }

    private void clear() { others.clear(); }

    private void run(String server) {
        long wait = 2000;
        while (thread == Thread.currentThread()) {
            long began = System.nanoTime();
            try (ThorLink now = new ThorLink(server, "/rooms", new byte[] {HELLO, VERSION})) {
                synchronized (this) {
                    if (thread != Thread.currentThread()) return;
                    asks = false;
                    link = now;
                }
                ThorLink.log("ghosts: connected");
                byte[] mine = mine();
                now.send(mine, 0, mine.length);
                Thread out = new Thread(() -> tell(now), "thor-ghosts-out");
                out.setDaemon(true);
                out.start();
                try {
                    while (hear(now.read())) { }
                    ThorLink.log("ghosts: this app is too old for the server, or it is full");
                    return;
                } finally {
                    out.interrupt();
                }
            } catch (IOException | RuntimeException e) {
                if (thread == Thread.currentThread()) ThorLink.log("ghosts: " + e);
            } finally {
                synchronized (this) {
                    if (thread == Thread.currentThread()) {
                        link = null;
                        clear();
                    }
                }
            }
            wait = System.nanoTime() - began > 60_000_000_000L ? 2000 : Math.min(wait * 2, 60000);
            try {
                Thread.sleep(wait + random.nextInt(1000)); // not everyone at once after the server was away
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    // ---- To the server

    private long last;
    private float lastX, lastZ;

    private void tell(ThorLink to) {
        boolean away = true;
        long pinged = System.currentTimeMillis();
        int told = 0;
        try {
            while (link == to) {
                Thread.sleep(EVERY_MS);
                int wish = !prefs.contains(NO_SPOILERS) ? 0 : !prefs.getBoolean(NO_SPOILERS, false) ? 2 : prefs.getBoolean(LIVE_LATE, false) ? 1 : 3;
                if (asks && wish != told) {
                    to.send(new byte[] {WISH, (byte) wish}, 0, 2);
                    told = wish;
                }
                ThorState s = state;
                if (walking(s) && !s.paused) {
                    to.send(pack(s), 0, move.length);
                    away = false;
                } else if (!away && !walking(s)) {
                    to.send(new byte[] {AWAY}, 0, 1);
                    away = true;
                }
                long now = System.currentTimeMillis();
                if (now - pinged > PING_MS) {
                    pinged = now;
                    to.ping();
                }
            }
        } catch (InterruptedException e) {
            return; // the reader ended
        } catch (IOException e) {
            // closed below
        }
        to.close(); // wakes the reader
    }

    private byte[] pack(ThorState s) {
        long now = System.nanoTime();
        double gone = Math.hypot(s.x - lastX, s.z - lastZ) / Math.max(.05, (now - last) / 1e9);
        last = now;
        lastX = s.x;
        lastZ = s.z;
        boolean girl = s.girl == ThorState.GIRL_HERE || s.girl == ThorState.GIRL_HELD;
        ByteBuffer.wrap(move).order(ByteOrder.LITTLE_ENDIAN).put((byte) MOVE).putFloat(s.x).putFloat(s.y).putFloat(s.z)
                .put((byte) Math.round(Math.atan2(s.faceX, s.faceZ) / (2 * Math.PI) * 256))
                .put((byte) (girl ? s.girl == ThorState.GIRL_HELD ? 3 : 1 : 0)).put((byte) s.stage).put((byte) Math.min(255, Math.round(gone / 4)))
                .putShort(near(girl, s.girlX - s.x)).putShort(near(girl, s.girlY - s.y)).putShort(near(girl, s.girlZ - s.z))
                .putShort((short) (now / 20_000_000L));
        return move;
    }

    private static short near(boolean there, float by) { return (short) (there ? Math.max(-32000, Math.min(32000, Math.round(by))) : 0); }

    /** The numbers of this device's own walks, so that nobody meets themselves. */
    private byte[] mine() {
        String[] kept = prefs.getString("walks", "").split(",");
        ByteBuffer out = ByteBuffer.allocate(1 + 4 * kept.length).order(ByteOrder.LITTLE_ENDIAN).put((byte) MINE);
        for (String one : kept) if (!one.isEmpty()) out.putInt(Integer.parseUnsignedInt(one, 16));
        return java.util.Arrays.copyOf(out.array(), out.position());
    }

    private void remember(int walk) {
        List<String> kept = new ArrayList<>(java.util.Arrays.asList(prefs.getString("walks", "").split(",")));
        kept.removeIf(String::isEmpty);
        kept.add(Integer.toHexString(walk));
        while (kept.size() > KEPT) kept.remove(0);
        prefs.edit().putString("walks", String.join(",", kept)).apply();
    }

    // ---- From the server

    /** False when it does not want us. */
    private boolean hear(byte[] message) {
        ByteBuffer in = ByteBuffer.wrap(message).order(ByteOrder.LITTLE_ENDIAN);
        switch (in.get()) {
            case WELCOME -> {
                name(in);
                online = in.getShort() & 0xffff;
                remember(in.getInt());
                asks = in.hasRemaining() && in.get() != 0;
            }
            case JOIN -> {
                int id = in.getShort() & 0xffff;
                others.put(id, new Other(name(in), in.get() == 0));
            }
            case LEAVE -> others.remove(in.getShort() & 0xffff);
            case STATE -> {
                for (int count = in.get() & 0xff; count > 0; count--) {
                    Other other = others.get(in.getShort() & 0xffff);
                    float[] at = {in.getFloat(), in.getFloat(), in.getFloat(), (float) ((in.get() & 0xff) / 256f * 2 * Math.PI), 0, 0, 0, 0};
                    int how = in.get();
                    in.get(); // the room: this one
                    at[4] = (in.get() & 0xff) * 4;
                    for (int i = 0; i < 3; i++) at[5 + i] = at[i] + in.getShort();
                    in.getShort();
                    if (other != null) other.move(at, (how & 1) != 0);
                }
            }
            case REFUSED -> { return false; }
            default -> { } // of a newer server
        }
        return true;
    }

    private static String name(ByteBuffer in) {
        return FIRST[(in.get() & 0xff) % FIRST.length] + " " + SECOND[(in.get() & 0xff) % SECOND.length];
    }

    /** For the log. */
    @Override public String toString() {
        StringBuilder out = new StringBuilder("online ").append(online());
        for (Map.Entry<Integer, Other> o : new TreeMap<>(others).entrySet()) {
            out.append("; ").append(o.getKey()).append(' ').append(o.getValue().name).append(o.getValue().here ? "" : " (walk)")
                    .append(String.format(java.util.Locale.ROOT, " %.0f,%.0f", o.getValue().x, o.getValue().z));
        }
        return out.toString();
    }
}
