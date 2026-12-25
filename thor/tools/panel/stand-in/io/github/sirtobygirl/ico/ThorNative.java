package io.github.sirtobygirl.ico;

/** The game's side for Look: a room from a dump (Thor.dump, read by tools/plan_view.py too). */
final class ThorNative {
    static float[] marks = {}, plan = {}, place = {};
    static float[] marks() { return marks; }
    static float[] plan() { return plan; }
    static float[] place(int stage) { return place.length == 4 ? place.clone() : null; }
    static void ghosts(float[] figures, int count) {}
    static void togetherBegin(boolean host, int delay) {}
    static void togetherEnd() {}
    static int togetherNext(byte[] into, int waitMs) { return 0; }
    static void togetherTake(byte[] message, int size) {}
    static String togetherStatus(int[] into) { return ""; }
}
