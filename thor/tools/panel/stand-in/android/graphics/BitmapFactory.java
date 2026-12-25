package android.graphics;

public class BitmapFactory {
    public static Bitmap decodeFile(String path) {
        try {
            return new Bitmap(javax.imageio.ImageIO.read(new java.io.File(path)));
        } catch (java.io.IOException none) {
            return null;
        }
    }
}
