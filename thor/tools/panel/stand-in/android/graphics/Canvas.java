package android.graphics;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayDeque;

public class Canvas {
    private Graphics2D g;
    private final ArrayDeque<Graphics2D> kept = new ArrayDeque<>();

    public Canvas(Bitmap bitmap) {
        g = bitmap.image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    }

    public int save() { kept.push(g); g = (Graphics2D) g.create(); return kept.size(); }
    public void restore() { g = kept.pop(); }
    public void translate(float x, float y) { g.translate(x, y); }
    public void scale(float x, float y) { g.scale(x, y); }
    public void rotate(float degrees) { g.rotate(Math.toRadians(degrees)); }
    public void setMatrix(Matrix matrix) { g.setTransform(matrix == null ? new AffineTransform() : matrix.at); }
    public boolean clipRect(float x, float y, float right, float bottom) { g.clip(new Rectangle2D.Float(x, y, right - x, bottom - y)); return true; }

    private void draw(Shape shape, Paint p) {
        mode(p, 1);
        g.setPaint(p.shader instanceof RadialGradient r ? r.paint : new Color(p.colour, true));
        if (p.style != Paint.Style.STROKE) g.fill(shape);
        if (p.style == Paint.Style.FILL) return;
        g.setStroke(new BasicStroke(p.width, p.cap == Paint.Cap.ROUND ? BasicStroke.CAP_ROUND : BasicStroke.CAP_BUTT,
                p.join == Paint.Join.ROUND ? BasicStroke.JOIN_ROUND : BasicStroke.JOIN_MITER));
        g.draw(shape);
    }

    private void mode(Paint p, float alpha) {
        int rule = p.mode == null ? AlphaComposite.SRC_OVER : p.mode.mode == PorterDuff.Mode.DST_IN ? AlphaComposite.DST_IN : AlphaComposite.SRC_ATOP;
        g.setComposite(AlphaComposite.getInstance(rule, alpha));
    }

    public void drawPath(Path path, Paint p) { draw(path.path, p); }
    public void drawCircle(float x, float y, float r, Paint p) { draw(new Ellipse2D.Float(x - r, y - r, 2 * r, 2 * r), p); }
    public void drawRect(float x, float y, float right, float bottom, Paint p) { draw(new Rectangle2D.Float(x, y, right - x, bottom - y), p); }
    public void drawRoundRect(RectF b, float rx, float ry, Paint p) { draw(new RoundRectangle2D.Float(b.left, b.top, b.width(), b.height(), 2 * rx, 2 * ry), p); }

    public void drawLine(float x, float y, float toX, float toY, Paint p) {
        Paint.Style style = p.style;
        p.style = Paint.Style.STROKE;
        draw(new Line2D.Float(x, y, toX, toY), p);
        p.style = style;
    }

    public void drawText(String text, float x, float y, Paint p) {
        mode(p, 1);
        g.setPaint(new Color(p.colour, true));
        g.setFont(p.font());
        float w = p.measureText(text);
        g.drawString(text, p.align == Paint.Align.LEFT ? x : p.align == Paint.Align.CENTER ? x - w / 2 : x - w, y);
    }

    public void drawBitmap(Bitmap b, Matrix matrix, Paint p) {
        mode(p, (p.colour >>> 24) / 255f);
        g.drawImage(b.image, matrix.at, null);
    }
    public void drawBitmap(Bitmap b, Rect from, Rect to, Paint p) { drawBitmap(b, from, new RectF(to.left, to.top, to.right, to.bottom), p); }
    public void drawBitmap(Bitmap b, Rect from, RectF to, Paint p) {
        mode(p, (p.colour >>> 24) / 255f);
        AffineTransform at = AffineTransform.getTranslateInstance(to.left, to.top);
        at.scale(to.width() / b.getWidth(), to.height() / b.getHeight());
        g.drawImage(b.image, at, null);
    }
}
