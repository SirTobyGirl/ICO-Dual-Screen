package io.github.sirtobygirl.ico;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;
import java.util.function.BooleanSupplier;

/**
 * Everything on the lower screen: the panel during play, and outside play the surface in which the game continues the top
 * screen's picture. A touch there brings the panel up for a while; a tap on a tab keeps it, one on the open tab puts it away. During a
 * movie it is black.
 */
@SuppressLint("ViewConstructor")
public final class ThorLowerView extends FrameLayout implements SurfaceHolder.Callback {
    /** Takes the surface, or null when it goes. Must not return before the old one is out of use. */
    public interface Target {
        void surface(Surface surface, int width, int height);
    }

    public static final int PANEL = 0, EXTENDED = 1, BLACK = 2;
    private static final long PEEK_MS = 6000;

    private final Target target;
    private final View panel, cover;
    private final BooleanSupplier busy;
    private int mode = PANEL;
    private long peekUntil;
    private boolean kept;
    private int own;

    /** While "busy" says so, the panel stays up: the player is typing, or reading a code out. */
    public ThorLowerView(Context context, View panel, BooleanSupplier busy, Target target) {
        super(context);
        this.busy = busy;
        this.panel = panel;
        this.target = target;
        SurfaceView picture = new SurfaceView(context);
        picture.getHolder().addCallback(this);
        cover = new View(context);
        cover.setBackgroundColor(Color.BLACK);
        cover.setVisibility(INVISIBLE);
        addView(picture, new LayoutParams(-1, -1));
        addView(cover, new LayoutParams(-1, -1));
        addView(panel, new LayoutParams(-1, -1));
        own = getChildCount();
    }

    /** Lays something over everything until it is answered. */
    public void lay(View over) { addView(over, new LayoutParams(-1, -1)); }

    /** What the screen is for; called with every look at the game. */
    public void show(int mode) {
        this.mode = mode;
        if (mode == PANEL) kept = false;
        arrange();
    }

    /** Puts the panel away at once, where the picture is there to take its place. */
    public void hide() {
        kept = false;
        peekUntil = 0;
        arrange();
    }

    /** The panel stays up until it is put away. */
    public void keep() {
        kept = mode != PANEL;
        arrange();
    }

    /** The picture can be seen: the game need not draw it otherwise. */
    public boolean pictureUp() { return mode == EXTENDED && panel.getVisibility() != VISIBLE; }

    private void arrange() {
        boolean panelUp = mode == PANEL || kept || SystemClock.uptimeMillis() < peekUntil || panel.getVisibility() == VISIBLE && busy.getAsBoolean();
        set(panel, panelUp);
        set(cover, mode == BLACK && !panelUp);
    }

    private void set(View view, boolean visible) {
        int wanted = visible ? VISIBLE : INVISIBLE;
        if (view.getVisibility() == wanted) return;
        view.setVisibility(wanted);
        // Which parts of the window let the picture's surface through is only worked out anew with a layout. Without one, a panel
        // that was hidden when the window opened is drawn and never seen.
        requestLayout();
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        if (mode == PANEL || getChildCount() > own) return false; // what lies over everything gets every touch
        boolean hidden = panel.getVisibility() != VISIBLE;
        // The rest of a touch lengthens the look, but not after it put the panel away.
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN || peekUntil != 0) peekUntil = SystemClock.uptimeMillis() + PEEK_MS;
        arrange();
        return hidden; // the touch that brings the panel up does nothing else
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent event) { return true; }

    @Override public void surfaceCreated(SurfaceHolder holder) {}
    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        target.surface(holder.getSurface(), width, height);
    }
    @Override public void surfaceDestroyed(SurfaceHolder holder) { target.surface(null, 0, 0); }

}
