package io.github.sirtobygirl.ico;

/** The game's side for Look. */
final class ThorNative {
    static void ghosts(float[] figures, int count) {}
    static void togetherBegin(boolean host, int delay) {}
    static void togetherEnd() {}
    static int togetherNext(byte[] into, int waitMs) { return 0; }
    static void togetherTake(byte[] message, int size) {}
    static String togetherStatus(int[] into) { return ""; }
}
