package io.github.sirtobygirl.ico;

import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.Settings;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * The Thor's stick lights, in the colours upstream gives a controller's light bar: white while Yorda's hand is held, dimmer when
 * she is only near, amber when she is not there, a red pulse when the Shadows carry her off, blue-white at the idol doors. The
 * player's own colours, brightness and on/off come from AYN's settings and are put back when the game is left; after a crash the marker file has them put back at the next start.
 * On a device without these lights nothing happens. Ported from Chronicle2-Dual-Screen.
 */
public final class ThorLights {
    private static final String TAG = "IcoThor";
    private static final String[] FILES = {"/sys/class/sn3112l/led/brightness", "/sys/class/sn3112r/led/brightness"};

    private final Context context;
    private final File marker;
    private final HandlerThread thread = new HandlerThread("thor-lights");
    private final Handler handler;
    private final int[] own = new int[2];
    private final boolean[] on = new boolean[2];
    private final String[] written = new String[2];
    private float brightness = 1;
    private int shown = -1;
    private boolean active;

    public ThorLights(Context context, File directory) {
        this.context = context;
        marker = new File(directory, "thor-lights-in-use");
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.post(() -> {
            if (marker.exists()) {
                if (read()) putBack();
                marker.delete();
            }
        });
    }

    private boolean read() {
        for (String file : FILES) if (!new File(file).canWrite()) return false;
        try {
            String colours = Settings.System.getString(context.getContentResolver(), "joystick_led_light_picker_color");
            String lit = Settings.System.getString(context.getContentResolver(), "joystick_light_enabled");
            if (colours == null || lit == null) return false;
            String[] colour = colours.split(","), enabled = lit.split(",");
            if (colour.length < 2 || enabled.length < 2) return false;
            for (int i = 0; i < 2; i++) {
                own[i] = Color.parseColor(colour[i].trim()) & 0xffffff;
                on[i] = enabled[i].trim().equals("1");
            }
            brightness = Settings.System.getFloat(context.getContentResolver(), "led_light_brightness_percent", 1f);
            return true;
        } catch (RuntimeException unreadable) {
            Log.w(TAG, "lights: the player's own colours cannot be read, so they are left alone", unreadable);
            return false;
        }
    }

    public void start() {
        shown = -1;
        handler.post(() -> {
            if (active || !read()) return;
            try {
                if (!marker.exists() && !marker.createNewFile()) return;
            } catch (IOException noMarker) {
                return; // without it a crash would leave our colours behind
            }
            active = true;
        });
    }

    public void stop() {
        handler.post(() -> {
            if (!active) return;
            active = false;
            putBack();
            marker.delete();
        });
    }

    public void close() {
        stop();
        thread.quitSafely();
        try {
            thread.join(500); // the process ends right after
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    public void show(ThorState state) {
        int colour = state != null && state.playing ? state.light : -1;
        if (colour == shown) return;
        shown = colour;
        if (colour < 0) {
            handler.post(this::showOwn);
            return;
        }
        handler.post(() -> {
            if (!active) return;
            for (int i = 0; i < 2; i++) write(i, colour, 1);
        });
    }

    private void showOwn() {
        if (active) putBack();
    }

    private void putBack() {
        for (int i = 0; i < 2; i++) write(i, own[i], 1);
    }

    private void write(int ring, int colour, float strength) {
        if (!on[ring]) return;
        float level = brightness * strength;
        int red = Color.red(colour), green = Color.green(colour), blue = Color.blue(colour);
        // At a few steps of brightness the strongest part stays on longest: the hue holds.
        int most = Math.max(red, Math.max(green, blue));
        String text = "1-" + level(red, level, red == most) + ":" + level(green, level, green == most) + ":"
                + level(blue, level, blue == most);
        if (text.equals(written[ring])) return;
        try (FileOutputStream out = new FileOutputStream(FILES[ring])) {
            out.write(text.getBytes(StandardCharsets.US_ASCII));
            written[ring] = text;
            if (Log.isLoggable("IcoLights", Log.DEBUG)) Log.d("IcoLights", ring + " " + text);
        } catch (IOException refused) {
            Log.w(TAG, "lights: ring " + ring + " did not take " + text);
        }
    }

    private static int level(int part, float strength, boolean lit) {
        return part == 0 || strength <= 0 ? 0 : Math.max(lit ? 1 : 0, Math.min(255, Math.round(part * strength)));
    }
}
