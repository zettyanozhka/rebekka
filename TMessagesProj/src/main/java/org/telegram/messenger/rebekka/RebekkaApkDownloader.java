package org.telegram.messenger.rebekka;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.voip.VoIPService;
import org.telegram.ui.VoIPFragment;

import java.io.File;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.OkHttpClient;

/** Explicit in-app OTA download. No Activity, account identifier or credential is held by a worker. */
public final class RebekkaApkDownloader {
    public enum State { IDLE, DOWNLOADING, VERIFYING, READY, CANCELLED, FAILED }
    public enum InstallResult { STARTED, PERMISSION_REQUIRED, UNAVAILABLE, NOT_READY }
    public enum StartResult { START_REQUESTED, START_REQUESTED_NOTIFICATIONS_HIDDEN, ALREADY_RUNNING, READY,
        POST_NOTIFICATIONS_REQUIRED, NOTIFICATIONS_DISABLED, NOT_FOREGROUND, INVALID_RELEASE, BUSY, FAILED }
    public enum NotificationAvailability { VISIBLE, POST_PERMISSION_REQUIRED, DISABLED }
    public static final String EXTRA_OPEN_OTA_STATUS = "rebekka_open_ota_status";
    public interface Listener { void changed(Snapshot snapshot); }
    public interface InstallCallback { void done(InstallResult result); }

    public static final class Snapshot {
        public final State state;
        public final RebekkaUpdateManifest release;
        public final long downloadedBytes;
        /** Stable bounded error category; never a URL, remote body, stack trace or account data. */
        public final String error;
        /** Opaque process-local foreground transfer identity. Never an account or device identifier. */
        public final String sessionId;

        private Snapshot(State state, RebekkaUpdateManifest release, long bytes, String error) {
            this(state, release, bytes, error, null);
        }

        private Snapshot(State state, RebekkaUpdateManifest release, long bytes, String error, String sessionId) {
            this.state = state;
            this.release = release;
            this.downloadedBytes = bytes;
            this.error = error;
            this.sessionId = sessionId;
        }

        public boolean isActive() { return state == State.DOWNLOADING || state == State.VERIFYING; }
    }

    private static final String CERT_SHA256 = "8d303bdba89fbcea5d5f99daae1a265ce446a7cf6aa3547543ec2f9242fc56eb";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "RebekkaApkDownload");
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        return thread;
    });
    private static final CopyOnWriteArrayList<WeakReference<Listener>> LISTENERS = new CopyOnWriteArrayList<>();
    private static volatile Snapshot snapshot = new Snapshot(State.IDLE, null, 0, null);
    private static Job current;

    private static final class Job implements RebekkaApkDownloadCore.Control {
        final RebekkaUpdateManifest release;
        final String sessionId;
        final long requestedAt;
        volatile boolean cancelled;
        volatile String failureReason;
        boolean started;
        volatile Call call;
        long lastProgressAt;

        Job(RebekkaUpdateManifest release) { this(release, null); }
        Job(RebekkaUpdateManifest release, String sessionId) {
            this.release = release;
            this.sessionId = sessionId;
            requestedAt = SystemClock.elapsedRealtime();
        }
        @Override public boolean cancelled() { return cancelled; }
        @Override public String authorization() throws IOException {
            return org.telegram.messenger.RebekkaPrivateUpdates.authorization(release);
        }
        @Override public void call(Call value) {
            call = value;
            if (cancelled && value != null) value.cancel();
        }
        @Override public void progress(long bytes) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (bytes == release.sizeBytes || now - lastProgressAt >= 150 || lastProgressAt == 0) {
                lastProgressAt = now;
                publish(this, State.DOWNLOADING, bytes, null);
            }
        }
        void cancel() {
            cancelled = true;
            Call running = call;
            if (running != null) running.cancel();
        }
    }

    private RebekkaApkDownloader() { }

    public static Snapshot snapshot() { return snapshot; }

    public static NotificationAvailability notificationAvailability(Context context) {
        return RebekkaApkDownloadService.notificationAvailability(context);
    }

    public static StartResult requestStartFromUser(Activity activity, RebekkaUpdateManifest release) {
        return requestStartFromUser(activity, release, false);
    }

    /** Explicit opt-out allows transfer without claiming notification-drawer visibility after a denial. */
    public static synchronized StartResult requestStartFromUser(Activity activity, RebekkaUpdateManifest candidate,
                                                                 boolean allowNotificationsHidden) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()
                || ApplicationLoader.mainInterfacePaused || SharedConfig.appLocked || SharedConfig.isWaitingForPasscodeEnter
                || VoIPService.getSharedInstance() != null || VoIPFragment.getInstance() != null) return StartResult.NOT_FOREGROUND;
        final RebekkaUpdateManifest release;
        try {
            release = RebekkaUpdateManifest.parse(candidate.toJson());
            if (release.versionCode <= installedVersion(activity) || !org.telegram.messenger.RebekkaPrivateUpdates.isAllowed(release)) return StartResult.INVALID_RELEASE;
        } catch (Exception invalid) { return StartResult.INVALID_RELEASE; }
        if (snapshot.isActive()) return matches(snapshot, release) ? StartResult.ALREADY_RUNNING : StartResult.BUSY;
        if (snapshot.state == State.READY && matches(snapshot, release)) return StartResult.READY;
        NotificationAvailability visibility = notificationAvailability(activity);
        if (!allowNotificationsHidden && visibility != NotificationAvailability.VISIBLE)
            return visibility == NotificationAvailability.POST_PERMISSION_REQUIRED ? StartResult.POST_NOTIFICATIONS_REQUIRED : StartResult.NOTIFICATIONS_DISABLED;
        if (current != null) current.cancel();
        Job job = new Job(release, UUID.randomUUID().toString());
        current = job;
        publish(job, State.DOWNLOADING, 0, null);
        try {
            // A short-lived memory-only session gates the service. Its Intent contains no URL, account or capability.
            Context application = activity.getApplicationContext();
            application.startForegroundService(RebekkaApkDownloadService.startIntent(application, job.sessionId));
            MAIN.postDelayed(() -> failUnclaimedServiceStart(job), 20000);
            return visibility == NotificationAvailability.VISIBLE ? StartResult.START_REQUESTED : StartResult.START_REQUESTED_NOTIFICATIONS_HIDDEN;
        } catch (Exception denied) {
            failSession(job.sessionId, "foreground_service_start_failed");
            return StartResult.FAILED;
        }
    }

    private static synchronized void failUnclaimedServiceStart(Job job) {
        if (current == job && !job.started && !job.cancelled && snapshot.isActive()) failSession(job.sessionId, "foreground_service_start_failed");
    }

    /** Called only by the non-exported service before it promotes itself. Process death clears this gate. */
    static synchronized RebekkaUpdateManifest pendingServiceRelease(String sessionId) {
        if (current == null || current.cancelled || current.started || sessionId == null || !sessionId.equals(current.sessionId)
                || SystemClock.elapsedRealtime() - current.requestedAt > 20000) return null;
        return current.release;
    }

    /** Network execution begins only after startForeground succeeded for this exact session. */
    static synchronized boolean beginForegroundSession(String sessionId) {
        if (pendingServiceRelease(sessionId) == null) return false;
        Job job = current;
        job.started = true;
        WORKER.execute(() -> download(job));
        return true;
    }

    static synchronized void cancelSession(String sessionId) {
        if (current != null && sessionId != null && sessionId.equals(current.sessionId) && snapshot.isActive()) cancel();
    }

    static synchronized void failSession(String sessionId, String error) {
        if (current == null || sessionId == null || !sessionId.equals(current.sessionId) || !snapshot.isActive()) return;
        current.failureReason = error;
        current.cancel();
        publish(current, State.FAILED, snapshot.downloadedBytes, error);
    }

    /** Hold the listener in the UI owner and remove it on pause; weak storage is an extra leak guard. */
    public static void addListener(Listener listener) {
        if (listener == null) return;
        removeListener(listener);
        WeakReference<Listener> reference = new WeakReference<>(listener);
        LISTENERS.add(reference);
        MAIN.post(() -> {
            Listener target = reference.get();
            if (target != null && LISTENERS.contains(reference)) target.changed(snapshot);
        });
    }

    public static void removeListener(Listener listener) {
        for (WeakReference<Listener> reference : LISTENERS) {
            Listener existing = reference.get();
            if (existing == null || existing == listener) LISTENERS.remove(reference);
        }
    }

    /** Legacy package-private instrumentation seam. Production UI must use requestStartFromUser. */
    @Deprecated
    static synchronized void start(RebekkaUpdateManifest candidate) {
        final RebekkaUpdateManifest release;
        try { release = RebekkaUpdateManifest.parse(candidate.toJson()); }
        catch (Exception invalid) { return; }
        if (current != null && !current.cancelled && snapshot.isActive() && same(current.release, release)) return;
        if (current != null) current.cancel();
        Job job = new Job(release);
        job.started = true;
        current = job;
        publish(job, State.DOWNLOADING, 0, null);
        WORKER.execute(() -> download(job));
    }

    /** Cancels network work but deliberately retains only this release's bounded private partial for retry. */
    public static synchronized void cancel() {
        if (current == null || !snapshot.isActive()) return;
        current.cancel();
        publish(current, State.CANCELLED, snapshot.downloadedBytes, null);
    }

    public static boolean matches(Snapshot value, RebekkaUpdateManifest release) {
        return value != null && value.release != null && release != null && same(value.release, release);
    }

    private static boolean same(RebekkaUpdateManifest first, RebekkaUpdateManifest second) {
        return first.versionCode == second.versionCode && first.sizeBytes == second.sizeBytes && first.sha256.equals(second.sha256);
    }

    private static void download(Job job) {
        OkHttpClient client = null;
        File partial = null;
        try {
            Context context = ApplicationLoader.applicationContext;
            if (!org.telegram.messenger.RebekkaPrivateUpdates.isAllowed(job.release)) throw new IOException("Private access unavailable");
            if (job.release.versionCode <= installedVersion(context)) throw new IOException("Version is not newer");
            File completed = releaseFile(context, job.release, false);
            partial = releaseFile(context, job.release, true);
            if (completed.isFile()) {
                publish(job, State.VERIFYING, completed.length(), null);
                try {
                    RebekkaApkDownloadCore.verifyBytes(completed, job.release, job);
                    verifyPackage(context, completed, job.release);
                    publish(job, State.READY, job.release.sizeBytes, null);
                    return;
                } catch (RebekkaApkDownloadCore.Cancelled stopped) { throw stopped; }
                catch (Exception invalidExisting) {
                    if (!completed.delete()) throw new IOException("Could not reset invalid update");
                }
            }
            client = new OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY)
                    .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(true)
                    .callTimeout(30, TimeUnit.MINUTES).connectTimeout(12, TimeUnit.SECONDS)
                    .readTimeout(30, TimeUnit.SECONDS).build();
            RebekkaApkDownloadCore.transfer(client, job.release, partial, job);
            publish(job, State.VERIFYING, job.release.sizeBytes, null);
            verifyPackage(context, partial, job.release);
            if (job.cancelled) throw new RebekkaApkDownloadCore.Cancelled();
            if (!partial.renameTo(completed)) throw new IOException("Could not finalize update");
            if (!completed.setReadOnly()) throw new IOException("Could not protect update");
            publish(job, State.READY, job.release.sizeBytes, null);
        } catch (RebekkaApkDownloadCore.Cancelled cancelled) {
            publish(job, State.CANCELLED, snapshot.downloadedBytes, null);
        } catch (Exception error) {
            publish(job, job.cancelled ? State.CANCELLED : State.FAILED, snapshot.downloadedBytes,
                    job.cancelled ? null : "download_or_verification_failed");
        } finally {
            if (client != null) {
                client.connectionPool().evictAll();
                client.dispatcher().executorService().shutdown();
            }
        }
    }

    private static synchronized void publish(Job job, State state, long bytes, String error) {
        if (current != job) return;
        if (job.cancelled && job.failureReason != null && (state == State.CANCELLED || state == State.FAILED)) {
            state = State.FAILED;
            error = job.failureReason;
        }
        if (job.cancelled && state != State.CANCELLED && !(state == State.FAILED && job.failureReason != null)) return;
        Snapshot next = new Snapshot(state, job.release, Math.max(0, Math.min(bytes, job.release.sizeBytes)), error, job.sessionId);
        snapshot = next;
        MAIN.post(() -> {
            if (snapshot != next) return; // A superseded request cannot overwrite a retry's UI.
            for (WeakReference<Listener> reference : LISTENERS) {
                Listener listener = reference.get();
                if (listener == null) LISTENERS.remove(reference);
                else listener.changed(next);
            }
        });
    }

    static File releaseFile(Context context, RebekkaUpdateManifest release, boolean partial) throws IOException {
        File root = new File(context.getFilesDir(), "rebekka-updates");
        if (!root.isDirectory() && !root.mkdirs()) throw new IOException("Update storage unavailable");
        File realRoot = root.getCanonicalFile();
        if (!realRoot.getParentFile().equals(context.getFilesDir().getCanonicalFile())) throw new IOException("Invalid update storage");
        String name = "Rebekka-" + release.versionCode + "-" + release.sha256 + (partial ? ".part" : ".apk");
        File result = new File(realRoot, name).getCanonicalFile();
        if (!realRoot.equals(result.getParentFile())) throw new IOException("Invalid update file");
        return result;
    }

    static long installedVersion(Context context) throws PackageManager.NameNotFoundException {
        if (!RebekkaUpdateManifest.PACKAGE_NAME.equals(context.getPackageName())) throw new SecurityException("Unexpected installed package");
        PackageInfo installed = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
        return version(installed);
    }

    /** A trusted transport digest is necessary but never substitutes Android package and signer checks. */
    static void verifyPackage(Context context, File apk, RebekkaUpdateManifest release) throws Exception {
        if (!RebekkaUpdateManifest.PACKAGE_NAME.equals(context.getPackageName())) throw new SecurityException("Unexpected installed package");
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageManager manager = context.getPackageManager();
        PackageInfo installed = manager.getPackageInfo(context.getPackageName(), flags);
        PackageInfo candidate = manager.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
        if (candidate == null || !RebekkaUpdateManifest.PACKAGE_NAME.equals(candidate.packageName)
                || version(candidate) != release.versionCode || version(candidate) <= version(installed)
                || !release.versionName.equals(candidate.versionName)) throw new SecurityException("Unexpected update package or version");
        Set<String> currentSigners = signerDigests(installed);
        Set<String> candidateSigners = signerDigests(candidate);
        if (currentSigners.size() != 1 || !currentSigners.contains(CERT_SHA256) || !currentSigners.equals(candidateSigners))
            throw new SecurityException("Unexpected update signer");
    }

    private static long version(PackageInfo info) { return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode; }

    private static Set<String> signerDigests(PackageInfo info) throws Exception {
        Signature[] signatures = Build.VERSION.SDK_INT >= 28
                ? (info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners()) : info.signatures;
        if (signatures == null || signatures.length == 0) throw new SecurityException("Unsigned update package");
        Set<String> digests = new HashSet<>();
        for (Signature signature : signatures) digests.add(RebekkaApkDownloadCore.hex(MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())));
        return digests;
    }

    /** Settings is separate from install: returning from it never starts installation automatically. */
    public static Intent buildPermissionIntent(Context context) {
        if (!RebekkaUpdateManifest.PACKAGE_NAME.equals(context.getPackageName())) throw new SecurityException("Unexpected installed package");
        return new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.getPackageName()));
    }

    static Intent buildInstallIntent(Context context, File apk, RebekkaUpdateManifest release) throws Exception {
        if (!org.telegram.messenger.RebekkaPrivateUpdates.isAllowed(release)) throw new SecurityException("Private access unavailable");
        if (!apk.getCanonicalFile().equals(releaseFile(context, release, false))) throw new SecurityException("Update outside private storage");
        verifyPackage(context, apk, release);
        Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".provider", apk);
        Intent intent = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setClipData(ClipData.newRawUri("Rebekka update", uri));
        return intent;
    }

    /** Invoke only from a user's Install tap. Rehashes on the worker, then opens the normal Android installer. */
    public static void install(Activity activity, RebekkaUpdateManifest release, InstallCallback callback) {
        Snapshot value = snapshot;
        if (!matches(value, release) || value.state != State.READY || !org.telegram.messenger.RebekkaPrivateUpdates.isAllowed(release)) {
            if (callback != null) callback.done(InstallResult.NOT_READY);
            return;
        }
        WeakReference<Activity> owner = new WeakReference<>(activity);
        WORKER.execute(() -> {
            Intent intent = null;
            InstallResult result = InstallResult.UNAVAILABLE;
            try {
                Context context = ApplicationLoader.applicationContext;
                File apk = releaseFile(context, release, false);
                RebekkaApkDownloadCore.verifyBytes(apk, release, new RebekkaApkDownloadCore.Control() {
                    public boolean cancelled() { return false; }
                    public void call(Call call) { }
                    public void progress(long bytes) { }
                });
                intent = buildInstallIntent(context, apk, release);
                result = Build.VERSION.SDK_INT >= 26 && !context.getPackageManager().canRequestPackageInstalls()
                        ? InstallResult.PERMISSION_REQUIRED : InstallResult.STARTED;
            } catch (Exception invalid) { }
            final Intent installIntent = intent;
            final InstallResult finalResult = result;
            MAIN.post(() -> {
                Activity target = owner.get();
                InstallResult actual = finalResult;
                if (snapshot != value || target == null || target.isFinishing() || target.isDestroyed() || !target.hasWindowFocus()
                        || ApplicationLoader.mainInterfacePaused || SharedConfig.appLocked || SharedConfig.isWaitingForPasscodeEnter
                        || VoIPService.getSharedInstance() != null || VoIPFragment.getInstance() != null)
                    actual = InstallResult.UNAVAILABLE;
                else if (!org.telegram.messenger.RebekkaPrivateUpdates.isAllowed(release)) actual = InstallResult.UNAVAILABLE;
                else if (finalResult == InstallResult.STARTED) {
                    try { target.startActivity(installIntent); }
                    catch (Exception unavailable) { actual = InstallResult.UNAVAILABLE; }
                }
                if (callback != null) callback.done(actual);
            });
        });
    }
}
