package io.github.sirtobygirl.ico;

import android.app.Activity;
import android.app.Presentation;
import android.content.Context;
import android.graphics.Color;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.util.Log;
import android.view.Display;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * The second display of a dual-screen handheld (the AYN Thor's lower screen). While the activity is in the
 * foreground a Presentation sits on it with a plain Android view, which draws on Android's own render thread and never
 * holds up the game. Displays that come and go are followed. Ported from Chronicle2-Dual-Screen.
 */
public final class ThorSecondScreen implements DisplayManager.DisplayListener {
    private static final String TAG = "IcoScreen2";

    /** Whatever fills the lower screen. All calls come on the UI thread. */
    public interface Panel {
        /** A new view for the display that just came. */
        View create(Context context);

        /** The display went away, or the game left the foreground. */
        void gone();
    }

    private final Activity activity;
    private final Panel panel;
    private final DisplayManager displays;
    private Presentation presentation;
    private int displayId = -1;
    private boolean running;

    public ThorSecondScreen(Activity activity, Panel panel) {
        this.activity = activity;
        this.panel = panel;
        this.displays = (DisplayManager) activity.getSystemService(Context.DISPLAY_SERVICE);
    }

    /** Foreground: watch the displays and put the presentation on the second one if there is one. */
    public void start() {
        if (running) return;
        running = true;
        displays.registerDisplayListener(this, null);
        refresh();
    }

    /** Background: take the presentation down. */
    public void stop() {
        if (!running) return;
        running = false;
        displays.unregisterDisplayListener(this);
        dismiss();
    }

    private Display pick() {
        int own = activity.getDisplay() != null ? activity.getDisplay().getDisplayId() : Display.DEFAULT_DISPLAY;
        for (Display display : displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
            if (display.getDisplayId() != own && display.getDisplayId() != Display.DEFAULT_DISPLAY) return display;
        }
        for (Display display : displays.getDisplays()) {
            if (display.getDisplayId() != own && display.getDisplayId() != Display.DEFAULT_DISPLAY
                    && display.getState() != Display.STATE_OFF) return display;
        }
        return null;
    }

    private void refresh() {
        activity.runOnUiThread(() -> {
            if (!running) return;
            Display display = pick();
            if (display == null) {
                dismiss();
            } else if (presentation == null || displayId != display.getDisplayId()) {
                dismiss();
                show(display);
            }
        });
    }

    private void show(Display display) {
        Log.i(TAG, "second display " + display.getDisplayId() + " " + display.getName() + " "
                + display.getMode().getPhysicalWidth() + "x" + display.getMode().getPhysicalHeight());
        try {
            presentation = new Presentation(activity, display) {
                @Override
                protected void onCreate(Bundle state) {
                    super.onCreate(state);
                    // Never take key focus: a focusable window here would take the controller away from the game's
                    // own window whenever the lower screen is touched (CLAUDE.md rule 5).
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
                    View view = panel.create(getContext());
                    FrameLayout root = new FrameLayout(getContext());
                    root.setBackgroundColor(Color.BLACK);
                    root.addView(view, new FrameLayout.LayoutParams(-1, -1));
                    setContentView(root, new ViewGroup.LayoutParams(-1, -1));
                }
            };
            displayId = display.getDisplayId();
            presentation.show();
        } catch (RuntimeException failed) {
            // A display that refuses a presentation (it went away, or is not one): carry on with one screen.
            Log.w(TAG, "no presentation on display " + display.getDisplayId(), failed);
            presentation = null;
            displayId = -1;
        }
    }

    private void dismiss() {
        if (presentation != null) {
            presentation.dismiss();
            panel.gone();
            presentation = null;
            displayId = -1;
        }
    }

    @Override public void onDisplayAdded(int id) { refresh(); }
    @Override public void onDisplayRemoved(int id) { refresh(); }
    @Override public void onDisplayChanged(int id) { if (id == displayId) refresh(); }
}
