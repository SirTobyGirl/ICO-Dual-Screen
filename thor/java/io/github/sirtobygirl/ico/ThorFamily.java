package io.github.sirtobygirl.ico;

import java.util.ArrayList;
import java.util.List;

/**
 * What is the same in every dual-screen game: the settings' names, their order and their line of help. The why is in Thor-Template's
 * FAMILY.md. A port does not change this file; a row the game adds under one of these names finds its place by itself.
 */
final class ThorFamily {
    static final String MODE = "Mode", BUTTONS = "Button colours", LIGHTS = "Stick lights", HIDE = "Hide panel in play",
            ALIGN = "Line up the two screens", ONLINE = "Online", SPOILERS = "Spoiler-free ghosts", LIVE = "Live players", FOLDER = "Save folder", FOLDER_STOP = "Stop using the save folder",
            UPDATES = "Auto updates", FEEDBACK = "Feedback", CRASH = "Share the last crash report";

    /** thor_game_mode's, in its order. */
    static final String[] MODES = {"Quality", "Performance", "Battery saver"};
    static final int QUALITY = 0, PERFORMANCE = 1, BATTERY = 2;

    /** Null is where the game's own rows go. */
    private static final String[][] ROWS = {
            {MODE, "A finer picture, a smoother one, or a longer battery"},
            {BUTTONS, "Prompts to match your own buttons"},
            {LIGHTS, "They follow the game; your own colours come back after"},
            {HIDE, "The picture on both screens; a touch brings the panel up"},
            {ALIGN, "So that the picture runs straight on behind the hinge"},
            null,
            {ONLINE, "See others where you are, and be seen, under a made-up name"},
            {SPOILERS, "They come later, the slowest first, without the end of their walk"},
            {LIVE, "Who is there now: seen at once, or after the same wait"},
            {FOLDER, "Keeps saves in step with Drive, Syncthing or a PC"},
            {FOLDER_STOP, "Your saves stay here and in the folder"},
            {UPDATES, "Looks for a new version at start, and asks first"},
            {FEEDBACK, "Problems and ideas, on GitHub"},
            {CRASH, "Read it first; it goes only where you send it"},
    };

    /** The next mode the game offers, in a direction. */
    static int nextMode(int mode, int direction, int offered) {
        for (int i = 0; i < MODES.length; i++) {
            mode = Math.floorMod(mode + direction, MODES.length);
            if ((offered >> mode & 1) != 0) break;
        }
        return mode;
    }

    private ThorFamily() {}

    private static int place(String name) {
        int own = 0;
        for (int i = 0; i < ROWS.length; i++) {
            if (ROWS[i] == null) own = i;
            else if (ROWS[i][0].equals(name)) return i;
        }
        return own;
    }

    static List<ThorPanelView.Setting> sorted(List<ThorPanelView.Setting> rows) {
        List<ThorPanelView.Setting> out = new ArrayList<>(rows);
        out.sort(java.util.Comparator.comparingInt(row -> place(row.name()))); // keeps the game's own rows in the game's order
        return out;
    }

    static String help(String name) {
        String[] row = ROWS[place(name)];
        return row == null ? "" : row[1];
    }
}
