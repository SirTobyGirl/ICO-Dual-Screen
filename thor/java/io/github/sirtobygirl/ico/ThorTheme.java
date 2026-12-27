package io.github.sirtobygirl.ico;

import android.graphics.Typeface;

/**
 * The panel's look, from the game's own menus (Thor-Promo's themes/ico.json is the same study): no boxes to speak of, slim letters,
 * the chosen line white and the rest slate.
 */
final class ThorTheme {
    static final int BACK = 0xff000000, CELL = 0xff0b0c0d, PRESSED = 0xff2a2d30, EDGE = 0xff2c3034;
    static final int ACCENT = 0xffffffff, TEXT = 0xffd6dadc, DIM = 0xff969ca2, OFF = 0xff4a4f54, WARN = 0xffd8553f, GOOD = 0xff8fc9a4;
    static final float ROUND = 6;
    static final Typeface FACE = Typeface.create("sans-serif-light", Typeface.NORMAL);
    /** Letter width, 1 = normal. */
    static final float SLIM = .86f;

    private ThorTheme() {}
}
