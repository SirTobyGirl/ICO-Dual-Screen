package android.graphics;

import java.awt.image.BufferedImage;

public class Bitmap {
    public enum Config { ARGB_8888 }
    public final BufferedImage image;
    public Bitmap(BufferedImage image) { this.image = image; }
    public static Bitmap createBitmap(int w, int h, Config config) { return new Bitmap(new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)); }
    public int getWidth() { return image.getWidth(); }
    public int getHeight() { return image.getHeight(); }
    public void recycle() {}
}
