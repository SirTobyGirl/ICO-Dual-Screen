package android.content;

public interface SharedPreferences {
    String getString(String key, String initial);
    boolean getBoolean(String key, boolean initial);
    int getInt(String key, int initial);
    boolean contains(String key);
    Editor edit();
    interface Editor {
        Editor putString(String key, String value);
        Editor putInt(String key, int value);
        Editor putBoolean(String key, boolean value);
        void apply();
    }
}
