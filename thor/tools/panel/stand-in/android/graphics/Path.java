package android.graphics;

import java.awt.geom.Path2D;

public class Path {
    public final Path2D.Float path = new Path2D.Float();
    public void rewind() { path.reset(); }
    public void moveTo(float x, float y) { path.moveTo(x, y); }
    public void lineTo(float x, float y) { path.lineTo(x, y); }
    public void quadTo(float x, float y, float toX, float toY) { path.quadTo(x, y, toX, toY); }
    public void close() { path.closePath(); }
}
