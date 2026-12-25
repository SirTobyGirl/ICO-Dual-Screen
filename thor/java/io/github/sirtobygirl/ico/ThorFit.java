package io.github.sirtobygirl.ico;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Where the lower screen lies under the top one, so that a picture across both runs straight on behind the hinge. All in parts of
 * the top screen's width. The Thor gives the same density for both its screens, so this cannot be asked of Android. The sizes here
 * were worked out from four photos of AlignActivity's picture on a Thor (docs/THOR_PORT.md, "Extended screen"); by the published
 * sizes the lower screen is 75.1 mm wide. The player can move it by eye.
 */
public final class ThorFit {
    /** The top screen's width in millimetres, to show the player lengths they can check with a ruler. */
    public static final float TOP_MM = 132.8f;
    private static final float WIDTH = 75.2f / TOP_MM, GAP = 20.5f / TOP_MM;

    /** The lower screen's width, the strip hidden between the two pictures, and how far right of the middle the lower one sits. */
    public float width, gap, side;

    public ThorFit() { reset(); }

    public void reset() {
        width = WIDTH;
        gap = GAP;
        side = 0;
    }

    public static ThorFit load(Context context) {
        SharedPreferences prefs = prefs(context);
        ThorFit fit = new ThorFit();
        fit.width = prefs.getFloat("fit-width", fit.width);
        fit.gap = prefs.getFloat("fit-gap", fit.gap);
        fit.side = prefs.getFloat("fit-side", fit.side);
        fit.limit();
        return fit;
    }

    public void save(Context context) {
        limit();
        prefs(context).edit().putFloat("fit-width", width).putFloat("fit-gap", gap).putFloat("fit-side", side).commit();
    }

    /** By these many millimetres. */
    public void move(float width, float gap, float side) {
        this.width += width / TOP_MM;
        this.gap += gap / TOP_MM;
        this.side += side / TOP_MM;
        limit();
    }

    private void limit() {
        width = Math.max(.4f, Math.min(1, width));
        gap = Math.max(0, Math.min(.3f, gap));
        side = Math.max(-.1f, Math.min(.1f, side));
    }

    /** The launcher and the game are two processes with one file. */
    @SuppressWarnings("deprecation")
    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("thor-settings", Context.MODE_PRIVATE | Context.MODE_MULTI_PROCESS);
    }
}
