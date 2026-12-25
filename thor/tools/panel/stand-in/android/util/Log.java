package android.util;

public class Log {
    public static int i(String tag, String text) { System.out.println(text); return 0; }
    public static int w(String tag, String text) { System.out.println(text); return 0; }
    public static int w(String tag, String text, Throwable why) { System.out.println(text + ": " + why); return 0; }
}
