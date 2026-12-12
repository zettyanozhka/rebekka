package android.content;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** In-memory preference fixture. No disk, Telegram or Android runtime involved. */
public final class Context {
    public final Map<String, MemoryPreferences> stores = new HashMap<>();
    public SharedPreferences getSharedPreferences(String name, int mode) {
        return stores.computeIfAbsent(name, ignored -> new MemoryPreferences());
    }
    public static final class MemoryPreferences implements SharedPreferences {
        public final Map<String, Object> values = new HashMap<>();
        public String getString(String key, String fallback) { return (String) values.getOrDefault(key, fallback); }
        @SuppressWarnings("unchecked")
        public Set<String> getStringSet(String key, Set<String> fallback) { return (Set<String>) values.getOrDefault(key, fallback); }
        public int getInt(String key, int fallback) { return (Integer) values.getOrDefault(key, fallback); }
        public Editor edit() {
            return new Editor() {
                private final Map<String, Object> updates = new HashMap<>();
                private final Set<String> deleted = new HashSet<>();
                public Editor putString(String key, String value) { updates.put(key, value); return this; }
                public Editor putStringSet(String key, Set<String> value) { updates.put(key, new HashSet<>(value)); return this; }
                public Editor putInt(String key, int value) { updates.put(key, value); return this; }
                public Editor remove(String key) { deleted.add(key); return this; }
                public void apply() { for (String key : deleted) values.remove(key); values.putAll(updates); }
            };
        }
    }
}
