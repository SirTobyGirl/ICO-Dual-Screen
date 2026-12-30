package io.github.sirtobygirl.ico;

/** One look at the game, in the order of thor/native/thor_live.h. */
public final class ThorState {
    public static final int VALUES = 26;
    public static final int GIRL_AWAY = 0, GIRL_HERE = 1, GIRL_HELD = 2, GIRL_TAKEN = 3;

    /** Playing: the boy is there. Scene: a scene holds him. */
    public final boolean playing, title, movie, paused, scene, canSaveState, gameOver;
    public final int tick, stage, girl, weapon, seconds, plan, light, shadows, beaten;
    public final float x, y, z, faceX, faceZ, cameraX, cameraZ, girlX, girlY, girlZ;

    boolean playing() { return playing; } // as the template's

    public ThorState(float[] v) {
        tick = (int) v[0];
        playing = v[1] != 0;
        stage = (int) v[2];
        title = v[3] != 0;
        movie = v[4] != 0;
        paused = v[5] != 0;
        scene = v[6] != 0;
        x = v[7];
        y = v[8];
        z = v[9];
        faceX = v[10];
        faceZ = v[11];
        cameraX = v[12];
        cameraZ = v[13];
        girl = (int) v[14];
        girlX = v[15];
        girlY = v[16];
        girlZ = v[17];
        weapon = (int) v[18];
        seconds = (int) v[19];
        plan = (int) v[20];
        light = (int) v[21];
        canSaveState = v[22] != 0;
        gameOver = v[23] != 0;
        shadows = (int) v[24];
        beaten = (int) v[25];
    }
}
