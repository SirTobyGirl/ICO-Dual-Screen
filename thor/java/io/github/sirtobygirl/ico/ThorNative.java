package io.github.sirtobygirl.ico;

/** thor/native/thor_android.c, inside libmain.so. All may be called from any thread once that is loaded. */
final class ThorNative {
    static final int SETTING = 1, STATE_SAVE = 2, STATE_LOAD = 3;

    private ThorNative() {}

    /** Fills in ThorState's values. */
    static native void state(float[] into);
    /** Kind, x, y, z, label of each thing in the room. */
    static native float[] marks();
    static native String room();
    /** The room's floors and walls: kind, attribute, corners, then x y z of each corner. */
    static native float[] plan();
    /** Turn, x, y, z of a room in the castle, or null. */
    static native float[] place(int stage);
    /** Development: the game's names for the kinds of things. */
    static native String kinds();
    /** Name, tab, value of each setting, a line each. */
    static native String settings();
    /** The four save states, a line each. */
    static native String states();
    /** Something for the game's thread to do between two frames. */
    static native void ask(int what, int a, int b);
    /** The pad buttons held on the lower screen. */
    static native void buttons(int held);
    /** How many times as far away the fog lies; 1: each room's own. */
    static native void fogDistance(float times);
    /** The caps of the button prompts: ThorButtons.WORDS. */
    static native void buttonCaps(int kind);
    /** The figures of others in the room (thor/render/thor_ghosts.h), twelve numbers each. */
    static native void ghosts(float[] figures, int count);
    /** Playing together (thor_lock_android.c): the other device is there; the pads go so many ticks ahead. */
    static native void togetherBegin(boolean host, int delay);
    static native void togetherEnd();
    /** The next message for the other device, from into[1] on: its size, 0 when none came in time. */
    static native int togetherNext(byte[] into, int waitMs);
    /** One from it, from message[1] on. */
    static native void togetherTake(byte[] message, int size);
    /** Step, waiting, percent, steps waited, checks apart; answers why the last one ended. */
    static native String togetherStatus(int[] into);
    /** The lower screen's surface for the game's picture, or null when it goes; returns once the old one is out of use. */
    static native void lowerSurface(android.view.Surface surface);
    /** What the lower screen shows, in parts of the top picture (thor/render/thor_view.h); high 0: nothing. */
    static native void lowerArea(float down, float wide, float high, float side);
}
