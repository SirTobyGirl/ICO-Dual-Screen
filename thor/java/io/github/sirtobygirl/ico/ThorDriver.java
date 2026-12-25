package io.github.sirtobygirl.ico;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** Hands the app's own Turnip package to thor/native/thor_driver.c, once after each install that brings one. */
final class ThorDriver {
    private ThorDriver() {}

    static void unpack(Context context, SharedPreferences prefs) {
        try {
            long installed = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
            if (prefs.getLong("turnip", 0) == installed) return;
            File part = new File(context.getFilesDir(), "thor-turnip.part");
            try (InputStream in = context.getAssets().open("thor-turnip.zip")) {
                Files.copy(in, part.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (FileNotFoundException none) {
                return; // built without it
            }
            if (!part.renameTo(new File(context.getFilesDir(), "thor-turnip.zip"))) throw new IOException("rename");
            prefs.edit().putLong("turnip", installed).apply();
        } catch (Exception e) {
            Log.w("IcoThor", "the graphics driver was not unpacked", e);
        }
    }
}
