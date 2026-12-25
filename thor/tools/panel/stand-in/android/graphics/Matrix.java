package android.graphics;

import java.awt.geom.AffineTransform;

public class Matrix {
    public final AffineTransform at = new AffineTransform();
    public void reset() { at.setToIdentity(); }
    public boolean postScale(float x, float y) { at.preConcatenate(AffineTransform.getScaleInstance(x, y)); return true; }
    public boolean postRotate(float degrees) { at.preConcatenate(AffineTransform.getRotateInstance(Math.toRadians(degrees))); return true; }
    public boolean postTranslate(float x, float y) { at.preConcatenate(AffineTransform.getTranslateInstance(x, y)); return true; }
}
