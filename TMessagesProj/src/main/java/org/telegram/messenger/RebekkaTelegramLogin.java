package org.telegram.messenger;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import android.util.Base64;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.LaunchActivity;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.concurrent.TimeUnit;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Opt-in Telegram OIDC proof for shared Rebekka appearance only. Telegram's
 * credentials and OAuth tokens stay with Telegram/the backend. The app stores
 * an opaque, scoped Rebekka session, encrypted with its non-exportable key.
 * No configuration request happens merely because a signed-in profile renders.
 */
public final class RebekkaTelegramLogin {
    private static final Object LOCK = new Object();
    private static final String KEY_ALIAS = "rebekka_verified_telegram_login_v1";
    private static final String FILE_NAME = "rebekka_verified_telegram_login_v1.bin";
    private static final int FILE_MAGIC = 0x524b4c31;
    private static final int MAX_VAULT = 16384;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HashMap<Integer, Session> SESSIONS = new HashMap<>();
    private static boolean loaded, storageReady = true;
    private static Pending pending;
    private static long generation;
    private static Attempt attempt;
    private static final okhttp3.OkHttpClient CLIENT = new okhttp3.OkHttpClient.Builder()
            .proxy(java.net.Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(18, TimeUnit.SECONDS)
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build();

    private RebekkaTelegramLogin() { }

    private static final class Session {
        final int account;
        final long owner, issued, expiry;
        final String token;
        Session(int account, long owner, String token, long issued, long expiry) {
            this.account = account; this.owner = owner; this.token = token; this.issued = issued; this.expiry = expiry;
        }
    }

    private static final class Pending {
        final int account;
        final long owner, created, deadline, elapsed;
        final String transaction, verifier;
        Pending(int account, long owner, String transaction, String verifier, long created, long deadline, long elapsed) {
            this.account = account; this.owner = owner; this.transaction = transaction; this.verifier = verifier;
            this.created = created; this.deadline = deadline; this.elapsed = elapsed;
        }
        boolean alive() {
            return RebekkaTelegramLoginPolicy.pendingTime(created, deadline, elapsed,
                    System.currentTimeMillis(), SystemClock.elapsedRealtime());
        }
    }

    private static final class Attempt {
        final long generation, owner;
        final int account;
        final WeakReference<BaseFragment> fragment;
        okhttp3.Call call;
        Attempt(int account, long owner, long generation, BaseFragment fragment) {
            this.account = account; this.owner = owner; this.generation = generation;
            this.fragment = new WeakReference<>(fragment);
        }
    }

    private static long owner(int account) {
        if (ApplicationLoader.applicationContext == null || !org.telegram.messenger.RebekkaAccountRegistry.contains(account)) return 0;
        UserConfig config = UserConfig.getInstance(account);
        long id = config.isClientActivated() ? config.getClientUserId() : 0;
        return id > 0 && id <= 9999999999999999L ? id : 0;
    }

    /** Opaque shared-profile write session, never an OAuth token or Telegram session. */
    public static String getToken(int account) {
        long own = owner(account);
        if (own <= 0) return null;
        boolean changed = false;
        String revoke = null;
        String result = null;
        synchronized (LOCK) {
            loadLocked();
            if (!storageReady) return null;
            Session value = SESSIONS.get(account);
            if (value != null && (value.owner != own || !RebekkaTelegramLoginPolicy.sessionTime(
                    value.issued, value.expiry, System.currentTimeMillis()))) {
                SESSIONS.remove(account);
                if (value.owner != own && value.expiry > System.currentTimeMillis()) revoke = value.token;
                persistLocked();
                changed = true;
            } else if (value != null) result = value.token;
        }
        if (changed) identityChanged(account);
        if (revoke != null) revoke(revoke);
        return result;
    }

    public static boolean isVerified(int account) { return getToken(account) != null; }

    /** A stale 401 must not erase a newer successful login for the same account. */
    public static void rejectSession(int account, String rejectedToken) {
        boolean changed = false;
        synchronized (LOCK) {
            loadLocked();
            Session value = SESSIONS.get(account);
            if (value != null && RebekkaTelegramLoginPolicy.same(value.token, rejectedToken)) {
                SESSIONS.remove(account); persistLocked(); changed = true;
            }
        }
        if (changed) identityChanged(account);
    }

    private static String tr(String ru, String en) {
        String language = LocaleController.getInstance().getCurrentLocale().getLanguage();
        return "ru".equals(language) || "uk".equals(language) || "be".equals(language) ? ru : en;
    }

    public static void start(BaseFragment fragment) {
        if (fragment == null || fragment.getParentActivity() == null) return;
        final int account = fragment.getCurrentAccount();
        final long own = owner(account);
        if (own <= 0 || UserConfig.selectedAccount != account) return;
        boolean ready;
        synchronized (LOCK) {
            loadLocked();
            ready = storageReady;
        }
        if (!ready) {
            fragment.showDialog(new AlertDialog.Builder(fragment.getParentActivity(), fragment.getResourceProvider())
                    .setTitle(tr("Защищённое подтверждение недоступно", "Secure verification unavailable"))
                    .setMessage(tr("Хранилище подтверждения повреждено или ключ устройства изменился. Можно сбросить только сохранённое подтверждение Rebekka и войти заново. Аккаунты Telegram, переписка и оформление не удаляются.",
                            "Verification storage is damaged or the device key changed. You can reset only the saved Rebekka verification and sign in again. Telegram accounts, messages and appearance settings are not deleted."))
                    .setPositiveButton(tr("Сбросить подтверждение", "Reset verification"), (dialog, which) -> {
                        boolean reset = resetStorage();
                        if (reset) start(fragment);
                        else unavailable(fragment);
                    }).setNegativeButton(tr("Отмена", "Cancel"), null).create());
            return;
        }
        fragment.showDialog(new AlertDialog.Builder(fragment.getParentActivity(), fragment.getResourceProvider())
                .setTitle(tr("Подтверждение Telegram", "Telegram verification"))
                .setMessage(tr("Telegram подтвердит, что этот аккаунт принадлежит тебе. Запрашиваются только ID и публичный профиль — без номера телефона, переписки и разрешения боту писать тебе.\n\nПосле подтверждения твой баннер, локальный статус и цвета будут видны другим пользователям Rebekka. Обои остаются личными. Обычный Telegram и настоящая подписка Premium не меняются. Для обычного использования Rebekka этот вход не нужен.",
                        "Telegram will confirm that you own this account. Only your ID and public profile are requested — not your phone number, messages, or permission for a bot to contact you.\n\nAfter verification, your banner, local status and colors become visible to other Rebekka users. Wallpapers remain private. Regular Telegram and real Premium subscriptions do not change. This sign-in is not required for normal Rebekka use."))
                .setPositiveButton(tr("Продолжить через Telegram", "Continue with Telegram"), (dialog, which) -> begin(fragment, account, own))
                .setNegativeButton(tr("Отмена", "Cancel"), null).create());
    }

    private static void begin(BaseFragment fragment, int account, long own) {
        if (owner(account) != own || UserConfig.selectedAccount != account || fragment.getParentActivity() == null) return;
        final Attempt current;
        synchronized (LOCK) {
            loadLocked();
            if (!storageReady) return;
            cancelAttemptLocked();
            pending = null;
            if (!persistLocked()) { unavailable(fragment); return; }
            current = new Attempt(account, own, ++generation, fragment);
            attempt = current;
        }
        current.call = request("config", null, null, (result, failure) -> {
            if (!isCurrent(current)) return;
            if (failure != null || result == null || !(result.opt("enabled") instanceof Boolean) || !result.optBoolean("enabled")) {
                fail(current, tr("Telegram Login ещё не настроен или временно недоступен. Оформление пока остаётся локальным.",
                        "Telegram Login is not configured yet or is temporarily unavailable. Your appearance remains local."));
                return;
            }
            final String verifier = random43();
            final JSONObject body = new JSONObject();
            try { body.put("expected_telegram_id", Long.toString(own)).put("code_challenge", challenge(verifier)); }
            catch (Exception ignored) { fail(current, null); return; }
            current.call = request("start", body, null, (response, error) -> {
                if (!isCurrent(current)) return;
                try {
                    if (error != null || response == null) throw new IOException();
                    String transaction = string(response, "transaction_id");
                    String url = RebekkaTelegramLoginPolicy.authorizationUrl(string(response, "authorization_url"));
                    long lifetime = number(response, "expires_in");
                    if (!RebekkaTelegramLoginPolicy.opaque43(transaction) || url == null || lifetime < 1 || lifetime > 600) throw new IOException();
                    BaseFragment screen = current.fragment.get();
                    if (screen == null || screen.getParentActivity() == null || screen.getParentActivity().isFinishing()) throw new IOException();
                    synchronized (LOCK) {
                        if (!isCurrentLocked(current)) return;
                        long now = System.currentTimeMillis();
                        pending = new Pending(account, own, transaction, verifier, now, now + lifetime * 1000, SystemClock.elapsedRealtime());
                        if (!persistLocked()) throw new IOException();
                        attempt = null;
                    }
                    // Open the official authorization page in the external browser, never an app WebView.
                    Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
                    screen.getParentActivity().startActivity(intent);
                } catch (Exception ignored) {
                    synchronized (LOCK) {
                        if (current.generation == generation) { pending = null; persistLocked(); attempt = null; }
                    }
                    fail(current, null);
                }
            });
        });
    }

    private static boolean isCurrent(Attempt value) { synchronized (LOCK) { return isCurrentLocked(value); } }
    private static boolean isCurrentLocked(Attempt value) {
        return attempt == value && generation == value.generation && owner(value.account) == value.owner
                && UserConfig.selectedAccount == value.account;
    }

    private static void fail(Attempt value, String text) {
        synchronized (LOCK) {
            if (generation != value.generation) return;
            if (attempt == value) attempt = null;
        }
        BaseFragment fragment = value.fragment.get();
        if (fragment != null) message(fragment.getParentActivity(), text == null
                ? tr("Не удалось подтвердить аккаунт. Попробуй ещё раз.", "Account verification failed. Please try again.") : text);
    }

    private static void unavailable(BaseFragment fragment) {
        message(fragment.getParentActivity(), tr("Не удалось сохранить защищённое подтверждение. Вход не начат.",
                "Secure verification could not be saved. Sign-in has not started."));
    }

    /** Only the dedicated callback Activity calls this. Extras and claimed account IDs are ignored. */
    public static void handleCallback(Activity activity, String raw) {
        RebekkaTelegramLoginPolicy.Callback callback = RebekkaTelegramLoginPolicy.callback(raw);
        final Pending captured;
        final long capturedGeneration;
        synchronized (LOCK) {
            loadLocked();
            if (!storageReady || callback == null || pending == null || !pending.alive()
                    || !RebekkaTelegramLoginPolicy.same(pending.transaction, callback.transactionId)
                    || owner(pending.account) != pending.owner || UserConfig.selectedAccount != pending.account) {
                callbackDone(activity, false, tr("Подтверждение истекло или не относится к этому аккаунту. Начни вход в Rebekka заново.",
                        "Verification expired or does not belong to this account. Start sign-in again from Rebekka."));
                return;
            }
            captured = pending;
            pending = null; // Durable consume BEFORE the finish request; duplicate intents cannot exchange it twice.
            cancelAttemptLocked();
            capturedGeneration = ++generation;
            if (!persistLocked()) {
                callbackDone(activity, false, tr("Не удалось открыть защищённое хранилище входа.", "Secure sign-in storage is unavailable."));
                return;
            }
        }
        if (callback.failed) {
            callbackDone(activity, false, tr("Вход Telegram не завершён. Настройки остались локальными.",
                    "Telegram sign-in was not completed. Your settings remain local."));
            return;
        }
        final JSONObject body = new JSONObject();
        try { body.put("transaction_id", captured.transaction).put("code", callback.code).put("code_verifier", captured.verifier); }
        catch (Exception ignored) { callbackDone(activity, false, null); return; }
        WeakReference<Activity> callbackActivity = new WeakReference<>(activity);
        request("finish", body, null, (result, error) -> {
            String token = null, previous = null;
            boolean saved = false;
            try {
                if (error != null || result == null) throw new IOException();
                token = string(result, "access_token");
                long lifetime = number(result, "expires_in");
                if (!RebekkaTelegramLoginPolicy.opaque43(token) || !"Bearer".equals(string(result, "token_type"))
                        || !RebekkaTelegramLoginPolicy.SCOPE.equals(string(result, "scope"))
                        || !Long.toString(captured.owner).equals(string(result, "telegram_id"))
                        || lifetime < 1 || lifetime > RebekkaTelegramLoginPolicy.MAX_SESSION_SECONDS) throw new IOException();
                synchronized (LOCK) {
                    if (generation != capturedGeneration || !storageReady || owner(captured.account) != captured.owner
                            || UserConfig.selectedAccount != captured.account) throw new IOException();
                    Session old = SESSIONS.get(captured.account);
                    if (old != null) previous = old.token;
                    long now = System.currentTimeMillis();
                    SESSIONS.put(captured.account, new Session(captured.account, captured.owner, token, now, now + lifetime * 1000));
                    saved = persistLocked();
                }
            } catch (Exception ignored) { }
            if (!saved && RebekkaTelegramLoginPolicy.opaque43(token)) revoke(token);
            if (saved) {
                if (previous != null && !RebekkaTelegramLoginPolicy.same(previous, token)) revoke(previous);
                identityChanged(captured.account);
            }
            callbackDone(callbackActivity.get(), saved, saved
                    ? tr("Аккаунт подтверждён. Общее оформление Rebekka включено.", "Account verified. Shared Rebekka appearance is enabled.")
                    : tr("Подтвердить аккаунт не удалось. Попробуй вход ещё раз.", "Account verification failed. Please sign in again."));
        });
    }

    private static void callbackDone(Activity activity, boolean success, String text) {
        if (activity == null) return;
        AndroidUtilities.runOnUIThread(() -> {
            if (activity.isDestroyed()) return;
            message(activity, text == null ? tr("Подтверждение не завершено.", "Verification was not completed.") : text);
            if (success) {
                try {
                    activity.startActivity(new Intent(activity, LaunchActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Exception ignored) { }
            }
            activity.finish();
        });
    }

    /** Forget immediately; the only post-logout request is best-effort revocation of an EXISTING session. */
    public static void logout(int account) {
        String token = null;
        synchronized (LOCK) {
            loadLocked();
            Session old = SESSIONS.remove(account);
            if (old != null) token = old.token;
            if (pending != null && pending.account == account) pending = null;
            if (attempt != null && attempt.account == account) cancelAttemptLocked();
            generation++;
            persistLocked();
        }
        identityChanged(account);
        if (token != null) revoke(token);
    }

    /** Membership invalidation is independent of metrics/privacy/network foreground state. */
    public static void onOwnAccountsChanged() {
        ArrayList<Session> removed = new ArrayList<>();
        ArrayList<Integer> changed = new ArrayList<>();
        synchronized (LOCK) {
            loadLocked();
            if (!storageReady) return;
            Iterator<Session> iterator = SESSIONS.values().iterator();
            while (iterator.hasNext()) {
                Session value = iterator.next();
                // During ApplicationLoader's account loading, unknown is not proof of logout.
                if (!UserConfig.getInstance(value.account).isConfigLoaded()) continue;
                if (owner(value.account) != value.owner || !RebekkaTelegramLoginPolicy.sessionTime(
                        value.issued, value.expiry, System.currentTimeMillis())) {
                    iterator.remove(); removed.add(value); changed.add(value.account);
                }
            }
            boolean pendingChanged = pending != null && (!pending.alive()
                    || (UserConfig.getInstance(pending.account).isConfigLoaded() && owner(pending.account) != pending.owner));
            if (pendingChanged) pending = null;
            boolean attemptChanged = attempt != null && owner(attempt.account) != attempt.owner;
            if (attemptChanged) cancelAttemptLocked();
            if (!removed.isEmpty() || pendingChanged || attemptChanged) { generation++; persistLocked(); }
        }
        for (int account : changed) identityChanged(account);
        for (Session value : removed) if (value.expiry > System.currentTimeMillis()) revoke(value.token);
    }

    private static void identityChanged(int account) {
        // Always defer: render-time expiry must not recursively refresh its own view tree.
        AndroidUtilities.runOnUIThread(() -> RebekkaSharedProfiles.onIdentityChanged(account), 1);
    }

    private static void cancelAttemptLocked() {
        if (attempt != null && attempt.call != null) attempt.call.cancel();
        attempt = null;
    }

    private static boolean resetStorage() {
        ArrayList<Integer> changed = new ArrayList<>();
        boolean result;
        synchronized (LOCK) {
            cancelAttemptLocked(); generation++;
            changed.addAll(SESSIONS.keySet());
            SESSIONS.clear(); pending = null;
            try {
                AtomicFile file = vault();
                file.delete();
                if (file.getBaseFile().exists() || new File(file.getBaseFile() + ".bak").exists()) throw new IOException();
                KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null); store.deleteEntry(KEY_ALIAS);
                loaded = true; storageReady = true; result = true;
            } catch (Exception ignored) { storageReady = false; result = false; }
        }
        for (int account : changed) identityChanged(account);
        return result;
    }

    private interface Reply { void done(JSONObject result, String error); }

    private static okhttp3.Call request(String endpoint, JSONObject body, String token, Reply callback) {
        try {
            if (!endpoint.matches("config|start|finish|logout") || !RebekkaTelegramLoginPolicy.ORIGIN.equals(RebekkaServices.ORIGIN)
                    || (token != null && (!"logout".equals(endpoint) || !RebekkaTelegramLoginPolicy.opaque43(token)))) throw new IOException();
            String encoded = body == null ? null : body.toString();
            if (encoded != null && encoded.getBytes(StandardCharsets.UTF_8).length > 4096) throw new IOException();
            okhttp3.Request.Builder builder = new okhttp3.Request.Builder().url(RebekkaServices.ORIGIN + "/api/app/telegram-login/" + endpoint)
                    .header("Cache-Control", "no-store").header("Accept", "application/json");
            if (token != null) builder.header("Authorization", "Bearer " + token);
            if (encoded != null) builder.post(okhttp3.RequestBody.create(okhttp3.MediaType.get("application/json"), encoded));
            okhttp3.Call call = CLIENT.newCall(builder.build());
            call.enqueue(new okhttp3.Callback() {
                @Override public void onFailure(okhttp3.Call ignored, IOException failure) { finish(null); }
                @Override public void onResponse(okhttp3.Call ignored, okhttp3.Response response) {
                    JSONObject result = null;
                    try (okhttp3.Response value = response) {
                        if (value.code() != 200 || value.body() == null || value.body().contentLength() > 8192) throw new IOException();
                        try (InputStream input = value.body().byteStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                            byte[] buffer = new byte[1024]; int count;
                            while ((count = input.read(buffer)) != -1) {
                                if (output.size() + count > 8192) throw new IOException();
                                output.write(buffer, 0, count);
                            }
                            result = json(output.toByteArray());
                        }
                    } catch (Exception ignoredError) { }
                    finish(result);
                }
                private void finish(JSONObject value) {
                    AndroidUtilities.runOnUIThread(() -> callback.done(value, value == null ? "Unavailable" : null));
                }
            });
            return call;
        } catch (Exception ignored) {
            AndroidUtilities.runOnUIThread(() -> callback.done(null, "Unavailable"));
            return null;
        }
    }

    private static void revoke(String token) {
        if (RebekkaTelegramLoginPolicy.opaque43(token)) request("logout", new JSONObject(), token, (result, error) -> { });
    }

    private static String random43() { byte[] bytes = new byte[32]; RANDOM.nextBytes(bytes); return b64(bytes); }
    private static String b64(byte[] value) { return Base64.encodeToString(value, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING); }
    private static String challenge(String verifier) throws Exception {
        return b64(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
    }

    private static String string(JSONObject object, String key) throws Exception {
        Object value = object.get(key);
        if (!(value instanceof String)) throw new IOException();
        return (String) value;
    }
    private static long number(JSONObject object, String key) throws Exception {
        Object value = object.get(key);
        if (!(value instanceof Integer) && !(value instanceof Long)) throw new IOException();
        return ((Number) value).longValue();
    }
    private static JSONObject json(byte[] value) throws Exception {
        JSONTokener parser = new JSONTokener(new String(value, StandardCharsets.UTF_8));
        Object object = parser.nextValue();
        if (!(object instanceof JSONObject) || parser.nextClean() != 0) throw new IOException();
        return (JSONObject) object;
    }

    private static AtomicFile vault() throws Exception {
        Context context = ApplicationLoader.applicationContext;
        if (context == null) throw new IOException();
        File directory = context.getNoBackupFilesDir();
        if (directory == null || !directory.isDirectory()) throw new IOException();
        return new AtomicFile(new File(directory, FILE_NAME));
    }

    private static byte[] aad() {
        return (ApplicationLoader.applicationContext.getPackageName() + ":rebekka-telegram-proof-v1")
                .getBytes(StandardCharsets.UTF_8);
    }

    private static SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(KEY_ALIAS)) {
            if (!create) throw new IOException();
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true).setKeySize(256).build());
            generator.generateKey();
        }
        return ((KeyStore.SecretKeyEntry) store.getEntry(KEY_ALIAS, null)).getSecretKey();
    }

    /** Whole payload is AEAD-authenticated, including each account-slot/owner binding. No backups. */
    private static void loadLocked() {
        if (loaded || ApplicationLoader.applicationContext == null) return;
        loaded = true;
        try {
            AtomicFile file = vault();
            if (!file.getBaseFile().exists() && !new File(file.getBaseFile() + ".bak").exists()) return;
            byte[] encrypted, iv = new byte[12];
            try (DataInputStream input = new DataInputStream(file.openRead())) {
                if (input.readInt() != FILE_MAGIC) throw new IOException();
                input.readFully(iv);
                int length = input.readInt();
                if (length < 16 || length > MAX_VAULT) throw new IOException();
                encrypted = new byte[length]; input.readFully(encrypted);
                if (input.read() != -1) throw new IOException();
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, iv));
            cipher.updateAAD(aad());
            byte[] clear = cipher.doFinal(encrypted);
            JSONObject root;
            try { root = json(clear); } finally { java.util.Arrays.fill(clear, (byte) 0); }
            if (number(root, "version") != 1) throw new IOException();
            JSONArray values = root.getJSONArray("sessions");
            if (values.length() > org.telegram.messenger.RebekkaAccountRegistry.slots().length) throw new IOException();
            for (int index = 0; index < values.length(); index++) {
                JSONObject value = values.getJSONObject(index);
                long slot = number(value, "account"), own = number(value, "owner");
                String token = string(value, "token");
                long issued = number(value, "issued"), expiry = number(value, "expiry");
                if (!org.telegram.messenger.RebekkaAccountRegistry.contains(slot) || own <= 0 || own > 9999999999999999L
                        || !RebekkaTelegramLoginPolicy.opaque43(token) || SESSIONS.containsKey((int) slot)
                        || issued <= 0 || expiry <= issued || expiry - issued > RebekkaTelegramLoginPolicy.MAX_SESSION_SECONDS * 1000) throw new IOException();
                SESSIONS.put((int) slot, new Session((int) slot, own, token, issued, expiry));
            }
            JSONObject value = root.optJSONObject("pending");
            if (value != null) {
                long slot = number(value, "account"), own = number(value, "owner");
                String transaction = string(value, "transaction"), verifier = string(value, "verifier");
                long created = number(value, "created"), deadline = number(value, "deadline"), elapsed = number(value, "elapsed");
                if (!org.telegram.messenger.RebekkaAccountRegistry.contains(slot) || own <= 0 || own > 9999999999999999L
                        || !RebekkaTelegramLoginPolicy.opaque43(transaction) || !RebekkaTelegramLoginPolicy.opaque43(verifier)) throw new IOException();
                Pending candidate = new Pending((int) slot, own, transaction, verifier, created, deadline, elapsed);
                if (candidate.alive()) pending = candidate;
            }
        } catch (Exception ignored) {
            SESSIONS.clear(); pending = null; storageReady = false;
        }
    }

    private static boolean persistLocked() {
        if (!storageReady || ApplicationLoader.applicationContext == null) return false;
        FileOutputStream stream = null;
        AtomicFile file = null;
        byte[] clear = null;
        try {
            file = vault();
            if (SESSIONS.isEmpty() && pending == null) {
                file.delete();
                if (file.getBaseFile().exists() || new File(file.getBaseFile() + ".bak").exists()) throw new IOException();
                return true;
            }
            JSONArray values = new JSONArray();
            for (Session value : SESSIONS.values()) values.put(new JSONObject().put("account", value.account)
                    .put("owner", value.owner).put("token", value.token).put("issued", value.issued).put("expiry", value.expiry));
            JSONObject root = new JSONObject().put("version", 1).put("sessions", values);
            if (pending != null) root.put("pending", new JSONObject().put("account", pending.account).put("owner", pending.owner)
                    .put("transaction", pending.transaction).put("verifier", pending.verifier).put("created", pending.created)
                    .put("deadline", pending.deadline).put("elapsed", pending.elapsed));
            clear = root.toString().getBytes(StandardCharsets.UTF_8);
            if (clear.length > MAX_VAULT - 16) throw new IOException();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key(true)); cipher.updateAAD(aad());
            byte[] encrypted = cipher.doFinal(clear), iv = cipher.getIV();
            if (iv.length != 12 || encrypted.length > MAX_VAULT) throw new IOException();
            stream = file.startWrite();
            DataOutputStream output = new DataOutputStream(stream);
            output.writeInt(FILE_MAGIC); output.write(iv); output.writeInt(encrypted.length); output.write(encrypted); output.flush();
            file.finishWrite(stream); stream = null;
            return true;
        } catch (Exception ignored) {
            if (file != null && stream != null) file.failWrite(stream);
            // Do not leave a failed consume/logout capable of restoring an old encrypted session.
            try { if (file != null) file.delete(); } catch (Exception ignoredDelete) { }
            try { KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null); store.deleteEntry(KEY_ALIAS); }
            catch (Exception ignoredKey) { }
            SESSIONS.clear(); pending = null; storageReady = false;
            return false;
        } finally { if (clear != null) java.util.Arrays.fill(clear, (byte) 0); }
    }

    private static void message(Activity activity, String text) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
    }
}
