package io.github.sirtobygirl.ico;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * ICO's own two-player mode over the internet: the host is Ico, the guest Yorda. Both devices run the whole game and exchange
 * only what is pressed (thor/native/thor_lock.c); this carries it through our server, which brings two together by a code.
 */
public final class ThorTogether {
    public enum Step { OFF, ASKING, WAITING, STARTING, PLAYING, FAILED }

    public static final String LETTERS = "ABCDEFGHJKMNPQRSTVWXYZ23456789"; // none that look alike
    public static final int CODE = 6;
    private static final int VERSION = 1, HOST = 1, JOIN = 2, IS_CODE = 1, IS_TOGETHER = 2, IS_REFUSED = 5;
    private static final byte DATA = 0, PING = 1, PONG = 2, BEGIN = 3; // between the two apps
    private static final int LARGEST = 32768, LOCK_OFF = 0, LOCK_PLAYING = 3, PINGS = 8;
    private static final long BEAT_MS = 8000;
    private static final float TICK_MS = 1000 / 30f;

    private volatile Session session;
    private volatile Step step = Step.OFF;
    private volatile String code = "", trouble = "";
    private volatile boolean hosting, late;
    private volatile int percent, delay;
    private volatile long endedAt;

    public Step step() { return step; }
    public boolean hosting() { return hosting; }
    /** What the other player types to join. */
    public String code() { return code; }
    /** Why it ended, in a few words. */
    public String trouble() { return trouble; }
    /** Whether that is news. */
    public boolean justEnded() { return step == Step.FAILED && System.nanoTime() - endedAt < 15_000_000_000L; }
    /** How much of the host's game has come across. */
    public int percent() { return percent; }
    /** Whether the game waits for the other player just now. */
    public boolean late() { return late; }
    /** Milliseconds from a button to what it does. */
    public int delay() { return Math.round(delay * TICK_MS); }
    public boolean on() { return step != Step.OFF && step != Step.FAILED; }

    public void host(String server) { begin(server, true, ""); }
    public void join(String server, String code) { begin(server, false, code); }

    private synchronized void begin(String server, boolean host, String code) {
        leave();
        hosting = host;
        this.code = host ? "" : code;
        trouble = "";
        percent = delay = 0;
        late = false;
        step = Step.ASKING;
        session = new Session(server, host, code);
        session.start();
    }

    public synchronized void leave() {
        Session old = session;
        session = null;
        step = Step.OFF;
        if (old != null) old.end();
    }

    private synchronized void ended(Session which, String why) {
        if (session != which) return;
        session = null;
        trouble = why;
        endedAt = System.nanoTime();
        step = why.isEmpty() ? Step.OFF : Step.FAILED;
        ThorLink.log("together ended: " + (why.isEmpty() ? "left" : why));
    }

    /** One game with one other player. */
    private final class Session extends Thread {
        private final String server, wanted;
        private final boolean host;
        private volatile ThorLink link;
        private volatile boolean over, begun;
        private volatile String why = "";

        Session(String server, boolean host, String wanted) {
            super("thor-together");
            setDaemon(true);
            this.server = server;
            this.host = host;
            this.wanted = wanted;
        }

        void end() {
            over = true;
            if (begun) ThorNative.togetherEnd();
            ThorLink was = link;
            if (was != null) was.closeSoon();
        }

        @Override public void run() {
            byte[] hello = host ? new byte[] {HOST, VERSION} : (new String(new char[] {JOIN, VERSION}) + wanted).getBytes(StandardCharsets.ISO_8859_1);
            try (ThorLink now = new ThorLink(server, "/coop", hello)) {
                link = now;
                if (over) return;
                thread(this::beat, "thor-together-beat");
                why = meet(now);
                if (why.isEmpty()) play(now);
            } catch (IOException | RuntimeException e) {
                ThorLink.log("together: " + e);
                if (why.isEmpty()) why = begun || step == Step.STARTING ? "The other player is gone" : "The server cannot be reached";
            } finally {
                over = true;
                if (begun) ThorNative.togetherEnd();
                ended(this, why);
            }
        }

        private void thread(Runnable what, String name) {
            Thread thread = new Thread(what, name);
            thread.setDaemon(true);
            thread.start();
        }

        /** The server lets go of the silent. */
        private void beat() {
            try {
                while (!over) {
                    Thread.sleep(BEAT_MS);
                    link.ping();
                }
            } catch (InterruptedException | IOException e) {
                // the reader notices
            }
        }

        /** Until both are there; the trouble, or nothing. */
        private String meet(ThorLink from) throws IOException {
            while (true) {
                byte[] message = from.read();
                switch (message[0]) {
                    case IS_CODE -> {
                        code = new String(message, 1, message.length - 1, StandardCharsets.US_ASCII);
                        if (session == this) step = Step.WAITING;
                    }
                    case IS_TOGETHER -> { return ""; }
                    case IS_REFUSED -> {
                        return message[1] == 3 ? "No game with this code" : message[1] == 2 ? "Too many players just now" : "This app is too old";
                    }
                    default -> { }
                }
            }
        }

        private void play(ThorLink link) throws IOException {
            if (session == this) step = Step.STARTING;
            float worst = 0;
            int pings = 0;
            if (host) ping(link);
            while (true) {
                byte[] message = link.read();
                if (message.length < 1) continue;
                switch (message[0]) {
                    case DATA -> { if (begun) ThorNative.togetherTake(message, message.length - 1); }
                    case PING -> {
                        message[0] = PONG;
                        link.send(message, 0, message.length);
                    }
                    case PONG -> {
                        // How far ahead the pads go: the way there, and as much again as the slowest of a few took longer.
                        float took = (System.nanoTime() - ByteBuffer.wrap(message).getLong(1)) / 1e6f;
                        if (++pings > 1) worst = Math.max(worst, took); // the first one warms the connection up
                        if (pings <= PINGS) ping(link);
                        else if (host && !begun) {
                            int ahead = Math.max(2, Math.min(15, (int) Math.ceil((worst / 2 + 15) / TICK_MS) + 1));
                            ThorLink.log("together: " + worst + " ms there and back at worst, " + ahead + " ticks ahead");
                            link.send(new byte[] {BEGIN, (byte) ahead}, 0, 2);
                            start(link, ahead);
                        }
                    }
                    case BEGIN -> { if (!host && !begun && message.length == 2) start(link, message[1]); }
                    default -> { }
                }
            }
        }

        private void ping(ThorLink link) throws IOException {
            link.send(ByteBuffer.allocate(9).put(PING).putLong(System.nanoTime()).array(), 0, 9);
        }

        private void start(ThorLink link, int ahead) {
            delay = ahead;
            ThorNative.togetherBegin(host, ahead);
            begun = true;
            thread(() -> pass(link), "thor-together-out");
        }

        /** What the game has for the other device, until it is over. */
        private void pass(ThorLink link) {
            byte[] piece = new byte[1 + LARGEST];
            int[] now = new int[5];
            long said = 0;
            try {
                while (!over) {
                    int size = ThorNative.togetherNext(piece, 200);
                    if (size > 0) {
                        piece[0] = DATA;
                        link.send(piece, 0, 1 + size);
                    }
                    String words = ThorNative.togetherStatus(now);
                    if (now[0] == LOCK_OFF && size == 0) {
                        why = words.isEmpty() ? "The other player is gone" : words;
                        break;
                    }
                    percent = now[2];
                    late = now[1] != 0;
                    if (session == this && now[0] != LOCK_OFF) step = now[0] == LOCK_PLAYING ? Step.PLAYING : Step.STARTING;
                    if (System.nanoTime() - said > 5_000_000_000L) {
                        said = System.nanoTime();
                        ThorLink.log("together: step " + now[0] + ", " + percent + " %, waited " + now[3] + " steps, apart " + now[4]);
                    }
                }
            } catch (IOException e) {
                // the reader notices
            }
            link.closeSoon();
        }
    }
}
