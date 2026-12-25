package android.view;

import android.content.Context;
import android.graphics.Canvas;

public class View {
    public View(Context context) {}
    public int getWidth() { return 1240; }
    public int getHeight() { return 1080; }
    public Context getContext() { return null; }
    public void setBackgroundColor(int colour) {}
    public void invalidate() {}
    public boolean postDelayed(Runnable run, long ms) { return true; }
    public void postInvalidateDelayed(long ms) {}
    protected void onDraw(Canvas canvas) {}
    public boolean onTouchEvent(MotionEvent event) { return false; }
    public void draw(Canvas canvas) { onDraw(canvas); }
}
