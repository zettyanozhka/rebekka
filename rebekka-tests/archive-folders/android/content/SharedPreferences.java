package android.content;

import java.util.Set;

/** Minimal compile-time Android stand-in; test scope only. */
public interface SharedPreferences {
    String getString(String key, String fallback);
    Set<String> getStringSet(String key, Set<String> fallback);
    int getInt(String key, int fallback);
    Editor edit();
    interface Editor {
        Editor putString(String key, String value);
        Editor putStringSet(String key, Set<String> value);
        Editor putInt(String key, int value);
        Editor remove(String key);
        void apply();
    }
}
