package android.graphics;

import java.awt.Color;

public class RadialGradient extends Shader {
    final java.awt.RadialGradientPaint paint;
    public RadialGradient(float x, float y, float radius, int[] colours, float[] stops, TileMode mode) {
        Color[] c = new Color[colours.length];
        float[] at = new float[c.length];
        for (int i = 0; i < c.length; i++) {
            c[i] = new Color(colours[i], true);
            at[i] = stops == null ? i / (c.length - 1f) : stops[i];
        }
        paint = new java.awt.RadialGradientPaint(x, y, radius, at, c);
    }
}
