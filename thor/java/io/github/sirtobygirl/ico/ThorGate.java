package io.github.sirtobygirl.ico;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;

/**
 * What the icon opens: looks at how the game last ended and at who installed it, and goes straight on to the game when there is nothing
 * to ask. Before the game's libraries load, so a game that crashes as it starts can still be reported, and one that is not to start doesn't.
 */
public final class ThorGate extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        fullscreen();
        SharedPreferences prefs = getSharedPreferences("thor-settings", Context.MODE_PRIVATE);
        ThorCrash crash = new ThorCrash(this, prefs, getExternalFilesDir(null));
        crash.ask(() -> ThorOrigin.check(this, this::play));
    }

    private void play() {
        if (isFinishing()) return;
        Intent game = new Intent(Intent.ACTION_MAIN).setClassName(this, ThorConfig.GAME);
        if (getIntent().getExtras() != null) game.putExtras(getIntent().getExtras()); // tests start the game with some
        startActivity(game);
        overridePendingTransition(0, 0);
        finish();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) fullscreen();
    }

    private void fullscreen() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    // ---- what the questions share

    static AlertDialog.Builder dialog(Activity activity, String title, String message) {
        return new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(title).setMessage(message).setCancelable(false);
    }

    /** Shows it; the controller's A presses the first button until the d-pad has picked one (on a touch screen none is picked at first). */
    static void show(Activity activity, AlertDialog dialog) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        dialog.show();
        Button first = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        dialog.setOnKeyListener((d, key, event) -> {
            if (first == null || key != KeyEvent.KEYCODE_BUTTON_A || dialog.getWindow().getDecorView().findFocus() instanceof Button) return false;
            if (event.getAction() == KeyEvent.ACTION_UP) first.performClick();
            return true;
        });
    }

    static void open(Activity activity, String page) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(page)));
        } catch (ActivityNotFoundException noBrowser) {
            Log.w(ThorConfig.TAG, "no browser for " + page);
        }
    }
}
