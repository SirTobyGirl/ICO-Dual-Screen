package io.github.sirtobygirl.ico;

import android.app.Activity;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;

/**
 * Keeps Android's own bars off the game. SDL hides them by View.setSystemUiVisibility, which does nothing when the flags are the ones it was
 * given before: bars that came back some other way stayed, a white line to swipe, and the picture shrank to make room for them (seen by a
 * player who starts the game from Cocoon, 2027-01-01). This asks again whenever the game comes to the front or the bars show.
 */
final class ThorBars {
    private static final int TRIES = 3;
    private static final long SOON_MS = 400, LATER_MS = 10000;

    private final View decor;
    private final WindowInsetsController bars;
    private final Runnable look = this::look;
    private int tries;
    private long tried;

    /** From the activity's onCreate, once it has its content. */
    static void hide(Activity activity) {
        if (Build.VERSION.SDK_INT < 30) return; // SDL's way is all there is
        View decor = activity.getWindow().getDecorView();
        WindowInsetsController bars = decor.getWindowInsetsController();
        if (bars == null) return;
        activity.getWindow().setDecorFitsSystemWindows(false); // the picture keeps its size even while they show
        new ThorBars(decor, bars);
    }

    private ThorBars(View decor, WindowInsetsController bars) {
        this.decor = decor;
        this.bars = bars;
        bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        bars.hide(WindowInsets.Type.systemBars());
        decor.getViewTreeObserver().addOnWindowFocusChangeListener(focused -> {
            if (!focused) return;
            tries = 0;
            bars.hide(WindowInsets.Type.systemBars());
            soon();
        });
        decor.setOnApplyWindowInsetsListener((view, insets) -> {
            if (showing(insets)) soon(); // not for a swipe: those bars are passing and are not told here
            return view.onApplyWindowInsets(insets);
        });
    }

    private void soon() {
        decor.removeCallbacks(look);
        decor.postDelayed(look, SOON_MS);
    }

    private void look() {
        if (!decor.hasWindowFocus() || !showing(decor.getRootWindowInsets())) return;
        long now = SystemClock.uptimeMillis();
        if (now - tried > LATER_MS) tries = 0;
        if (tries == TRIES) return; // Android wants them there: no endless quarrel
        tried = now;
        Log.i(ThorConfig.TAG, "bars: Android's are showing, hidden again (" + ++tries + ")");
        if (tries > 1) bars.show(WindowInsets.Type.systemBars()); // or the next line asks for nothing new
        bars.hide(WindowInsets.Type.systemBars());
        soon();
    }

    private static boolean showing(WindowInsets insets) {
        return insets != null && (insets.isVisible(WindowInsets.Type.navigationBars()) || insets.isVisible(WindowInsets.Type.statusBars()));
    }
}
