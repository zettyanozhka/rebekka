package app.rebekka.servicesinstrumentation;

import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import org.json.JSONObject;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/** Isolated reader/parser fixture; signed-out owned emulator only, no keys, login or HTTP. */
public final class SharedProfilesFixture {
    private static int assertions;
    private static final long ID = 900000000123L;
    private static final String MEDIA_ID = "abcd1234-5678-4abc-9abc-123456789abc";
    private SharedProfilesFixture() { }
    public static JSONObject run(Instrumentation test) throws Exception {
        assertions = 0;
        check("ranchu".equals(Build.HARDWARE) || "goldfish".equals(Build.HARDWARE), "Owned emulator required");
        Context context = test.getTargetContext();
        check("app.rebekka.messenger.web".equals(context.getPackageName()), "Signed Rebekka target required");
        ClassLoader loader = context.getClassLoader();
        Class<?> configs = Class.forName("org.telegram.messenger.UserConfig", true, loader);
        for (int a = 0; a < configs.getField("MAX_ACCOUNT_COUNT").getInt(null); a++)
            check(!Boolean.TRUE.equals(configs.getMethod("isClientActivated").invoke(configs.getMethod("getInstance", int.class).invoke(null, a))), "Signed-out only");
        Class<?> shared = Class.forName("org.telegram.messenger.RebekkaSharedProfiles", true, loader);
        Class<?> entry = Class.forName("org.telegram.messenger.RebekkaSharedProfiles$Entry", true, loader);
        Constructor<?> parse = entry.getDeclaredConstructor(long.class, JSONObject.class); parse.setAccessible(true);
        Class<?> users = Class.forName("org.telegram.messenger.UserObject", true, loader);
        Class<?> premium = Class.forName("org.telegram.messenger.RebekkaLocalPremium", true, loader);
        Class<?> userType = Class.forName("org.telegram.tgnet.TLRPC$User", true, loader);
        Class<?> app = Class.forName("org.telegram.messenger.ApplicationLoader", true, loader);
        Object peer = Class.forName("org.telegram.tgnet.TLRPC$TL_user", true, loader).getConstructor().newInstance();
        userType.getField("id").setLong(peer, ID);
        SharedPreferences services = context.getSharedPreferences("rebekka_services_v1", Context.MODE_PRIVATE);
        SharedPreferences features = context.getSharedPreferences("rebekka_features", Context.MODE_PRIVATE);
        Map<String, ?> savedServices = services.getAll(), savedFeatures = features.getAll();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicReference<JSONObject> result = new AtomicReference<>();
        test.runOnMainSync(() -> {
            Map<Long, Object> cache = null; Map<Long, Object> savedCache = null;
            boolean paused = true;
            try {
                paused = app.getField("mainInterfacePaused").getBoolean(null);
                app.getField("mainInterfacePaused").setBoolean(null, true);
                @SuppressWarnings("unchecked") Map<Long, Object> current = (Map<Long, Object>) field(shared, "USERS").get(null);
                cache = current; savedCache = new LinkedHashMap<>(cache);
                check(services.edit().putBoolean("automatic_privacy_acceptance_v2", true).commit(), "Reader consent fixture");
                check(features.edit().putBoolean("localPremium", false).commit(), "Reader's own local Premium remains OFF");
                check(!Boolean.TRUE.equals(shared.getMethod("canPublish", int.class).invoke(null, 0)), "Signed-out account cannot publish even without Login");
                JSONObject original = profile();
                Object parsed = parse.newInstance(ID, original);
                cache.put(ID, parsed);
                check(((Integer) users.getMethod("getColorId", userType).invoke(null, peer)) == 4, "Shared name color renders");
                check(((Integer) users.getMethod("getProfileColorId", userType).invoke(null, peer)) == 2, "Shared profile color renders");
                check(((Long) users.getMethod("getEmojiId", userType).invoke(null, peer)) == 55L, "Shared name pattern renders");
                check(((Long) users.getMethod("getProfileEmojiId", userType).invoke(null, peer)) == 66L, "Shared profile pattern renders");
                check(((Long) users.getMethod("getEmojiStatusDocumentId", userType).invoke(null, peer)) == 123456L, "Shared emoji status renders");
                check(Boolean.TRUE.equals(premium.getMethod("premiumAppearance", userType).invoke(null, peer)), "Shared star appearance");
                check(Boolean.TRUE.equals(premium.getMethod("explainsLocalAppearance", userType).invoke(null, peer)), "Shared appearance explicitly labelled Rebekka");
                check(!userType.getField("premium").getBoolean(peer), "Real Telegram Premium unchanged");
                check(userType.getField("emoji_status").get(peer) == null, "TL status untouched");
                check(userType.getField("color").get(peer) == null, "TL name color untouched");
                check(userType.getField("profile_color").get(peer) == null, "TL profile color untouched");
                JSONObject expired = profile(); expired.getJSONObject("settings").put("status_until", 1);
                cache.put(ID, parse.newInstance(ID, expired));
                check(users.getMethod("getEmojiStatusDocumentId", userType).invoke(null, peer) == null, "Expired shared status hidden");
                JSONObject disabled = profile(); disabled.getJSONObject("settings").put("local_premium", false);
                cache.put(ID, parse.newInstance(ID, disabled));
                check(!Boolean.TRUE.equals(premium.getMethod("premiumAppearance", userType).invoke(null, peer)), "Shared OFF restores real Premium state");
                cache.put(ID, parsed);
                check(services.edit().putBoolean("automatic_privacy_acceptance_v2", false).commit(), "Revoke local read consent");
                check(shared.getMethod("settings", long.class).invoke(null, ID) == null, "Read overlay immediately hidden after revoke");
                check(!Boolean.TRUE.equals(premium.getMethod("premiumAppearance", userType).invoke(null, peer)), "No stale star after revoke");
                for (String field : new String[]{"status_document_id", "status_until", "name_color", "profile_color", "background_emoji_id", "profile_background_emoji_id"}) {
                    JSONObject bad = profile(); bad.getJSONObject("settings").put(field, 1.5);
                    rejected(parse, bad, "Reject floating " + field);
                }
                JSONObject wrongId = profile().put("telegram_id", "777"); rejected(parse, wrongId, "Reject wrong profile ID");
                JSONObject detailed = profile(); detailed.getJSONObject("banner").put("size_bytes", 1000001);
                check(parse.newInstance(ID, detailed) != null, "High-quality banner metadata above old one MB limit accepted");
                JSONObject huge = profile(); huge.getJSONObject("banner").put("size_bytes", 32L * 1024 * 1024 + 1); rejected(parse, huge, "Reject oversized banner beyond safety quota");
                JSONObject remote = profile(); remote.getJSONObject("banner").put("url", "https://foreign.invalid/banner"); rejected(parse, remote, "Reject foreign media origin");
                JSONObject query = profile(); query.getJSONObject("banner").put("url", "/api/app/shared-profiles/" + ID + "/" + MEDIA_ID + "/banner?token=x"); rejected(parse, query, "Reject media query credentials");
                JSONObject flag = profile(); flag.getJSONObject("settings").put("local_premium", 1); rejected(parse, flag, "Reject coerced Boolean");
                JSONObject oldNames = profile();
                oldNames.getJSONObject("settings").remove("background_emoji_id");
                oldNames.getJSONObject("settings").remove("profile_background_emoji_id");
                oldNames.getJSONObject("settings").put("name_pattern", 55L).put("profile_pattern", 66L);
                rejected(parse, oldNames, "Legacy pattern names must not silently clear shared patterns");
                result.set(new JSONObject().put("assertions", assertions).put("real_accounts_used", false)
                        .put("http_used", false).put("shared_read_overlay_and_strict_parser", true).put("high_quality_banner_metadata_accepted", true)
                        .put("telegram_login_required", false).put("server_identity_verified", false)
                        .put("telegram_user_objects_unchanged", true).put("live_login_and_other_device_tested", false));
            } catch (Throwable error) { failure.set(error); }
            finally {
                try {
                    if (cache != null) { cache.clear(); if (savedCache != null) cache.putAll(savedCache); }
                    restore(services, savedServices); restore(features, savedFeatures);
                    app.getField("mainInterfacePaused").setBoolean(null, paused);
                } catch (Throwable error) { failure.set(error); }
            }
        });
        if (failure.get() != null) throw new Exception("Shared profiles fixture failed", failure.get());
        return result.get();
    }
    private static JSONObject profile() throws Exception {
        return new JSONObject().put("telegram_id", Long.toString(ID)).put("updated_at", 1)
                .put("settings", new JSONObject().put("local_premium", true).put("status_document_id", 123456L)
                        .put("status_until", 0).put("status_builtin_star", false).put("name_color", 4)
                        .put("profile_color", 2).put("background_emoji_id", 55L).put("profile_background_emoji_id", 66L))
                .put("banner", new JSONObject().put("id", MEDIA_ID).put("mime", "image/jpeg").put("size_bytes", 100)
                        .put("sha256", new String(new char[64]).replace('\0', 'a'))
                        .put("url", "/api/app/shared-profiles/" + ID + "/" + MEDIA_ID + "/banner"));
    }
    private static void rejected(Constructor<?> parser, JSONObject value, String label) throws Exception {
        try { parser.newInstance(ID, value); throw new AssertionError(label); }
        catch (InvocationTargetException expected) { check(expected.getCause() instanceof Exception, label); }
    }
    private static Field field(Class<?> c, String name) throws Exception { Field f = c.getDeclaredField(name); f.setAccessible(true); return f; }
    private static void check(boolean result, String label) { assertions++; if (!result) throw new AssertionError(label); }
    @SuppressWarnings("unchecked") private static void restore(SharedPreferences preferences, Map<String, ?> saved) {
        SharedPreferences.Editor e = preferences.edit().clear();
        for (Map.Entry<String, ?> item : saved.entrySet()) {
            Object v = item.getValue(); String k = item.getKey();
            if (v instanceof String) e.putString(k, (String) v);
            else if (v instanceof Boolean) e.putBoolean(k, (Boolean) v);
            else if (v instanceof Long) e.putLong(k, (Long) v);
            else if (v instanceof Integer) e.putInt(k, (Integer) v);
            else if (v instanceof Float) e.putFloat(k, (Float) v);
            else if (v instanceof Set) e.putStringSet(k, (Set<String>) v);
            else throw new AssertionError("Unsupported fixture preference");
        }
        if (!e.commit()) throw new AssertionError("Failed to restore fixture preferences");
    }
}
