package android.graphics;

import java.awt.Font;
import java.awt.font.FontRenderContext;

public class Paint {
    public static final int ANTI_ALIAS_FLAG = 1, FILTER_BITMAP_FLAG = 2;
    public enum Style { FILL, STROKE, FILL_AND_STROKE }
    public enum Align { LEFT, CENTER, RIGHT }
    public enum Cap { BUTT, ROUND }
    public enum Join { MITER, ROUND }
    Style style = Style.FILL;
    Align align = Align.LEFT;
    Cap cap = Cap.BUTT;
    Join join = Join.MITER;
    float width, size = 12, spacing, slim = 1;
    int colour = 0xff000000;
    Shader shader;
    PorterDuffXfermode mode;
    public Paint() {}
    public Paint(int flags) {}
    public void setStyle(Style style) { this.style = style; }
    public void setTextAlign(Align align) { this.align = align; }
    public void setStrokeCap(Cap cap) { this.cap = cap; }
    public void setStrokeJoin(Join join) { this.join = join; }
    public void setStrokeWidth(float width) { this.width = width; }
    public void setTextSize(float size) { this.size = size; }
    public void setTextScaleX(float slim) { this.slim = slim; }
    public void setLetterSpacing(float spacing) { this.spacing = spacing; }
    public void setColor(int colour) { this.colour = colour; }
    public void setAlpha(int alpha) { colour = colour & 0xffffff | alpha << 24; }
    public void setShader(Shader shader) { this.shader = shader; }
    public void setTypeface(Typeface face) {}
    public void setFilterBitmap(boolean on) {}
    public void setXfermode(PorterDuffXfermode mode) { this.mode = mode; }
    Font font() {
        Font font = new Font("SansSerif", Font.PLAIN, 1).deriveFont(size).deriveFont(java.awt.geom.AffineTransform.getScaleInstance(slim, 1));
        return spacing == 0 ? font : font.deriveFont(java.util.Map.of(java.awt.font.TextAttribute.TRACKING, spacing));
    }
    public float measureText(String text) {
        return (float) font().getStringBounds(text, new FontRenderContext(null, true, true)).getWidth();
    }
}
