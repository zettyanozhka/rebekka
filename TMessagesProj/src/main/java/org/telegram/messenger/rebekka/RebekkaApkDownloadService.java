package org.telegram.messenger.rebekka;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.LaunchActivity;

import java.util.Locale;

/** User-initiated anonymous APK transfer only. No account, boot restart, browser or installer work. */
public final class RebekkaApkDownloadService extends Service {
    static final String ACTION_START = "app.rebekka.messenger.OTA_DOWNLOAD_START";
    static final String ACTION_CANCEL = "app.rebekka.messenger.OTA_DOWNLOAD_CANCEL";
    static final String EXTRA_SESSION = "ota_download_session";
    public static final String CHANNEL_ID = "rebekka_ota_updates_v1";
    public static final int NOTIFICATION_ID = 710122;
    private final Handler main = new Handler(Looper.getMainLooper());
    private String sessionId;
    private RebekkaUpdateManifest release;
    private RebekkaApkDownloader.Snapshot latest;
    private RebekkaApkDownloader.Listener listener;
    private boolean foreground;
    private boolean terminalHandled;
    private int latestStartId;
    private long lastNotificationAt;
    private PowerManager.WakeLock wakeLock;
    private final Runnable safetyDeadline = () -> {
        RebekkaApkDownloader.failSession(sessionId, "download_time_limit");
        finishTerminal(RebekkaApkDownloader.snapshot());
        stopSelf();
    };
    private final Runnable deferredProgress = () -> {
        if (!terminalHandled && latest != null && latest.isActive()) publishProgress(latest);
    };

    static Intent startIntent(Context context, String sessionId) {
        return new Intent(context, RebekkaApkDownloadService.class).setAction(ACTION_START).putExtra(EXTRA_SESSION, sessionId);
    }

    public static RebekkaApkDownloader.NotificationAvailability notificationAvailability(Context context) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            return RebekkaApkDownloader.NotificationAvailability.POST_PERMISSION_REQUIRED;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) return RebekkaApkDownloader.NotificationAvailability.DISABLED;
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL_ID);
        return channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE
                ? RebekkaApkDownloader.NotificationAvailability.DISABLED : RebekkaApkDownloader.NotificationAvailability.VISIBLE;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        // Even an ignored stale action advances Android's latest delivered startId.
        // Terminal cleanup must stop that delivered command too, without cancelling
        // a newer transfer merely because its predecessor's action arrived late.
        latestStartId = startId;
        if (intent == null) { stopSelfResult(startId); return START_NOT_STICKY; }
        String requestedSession = intent.getStringExtra(EXTRA_SESSION);
        if (ACTION_CANCEL.equals(intent.getAction())) {
            // A stale notification action must never cancel a later retry/new release.
            if (sessionId != null && sessionId.equals(requestedSession)) {
                RebekkaApkDownloader.cancelSession(sessionId);
                finishTerminal(RebekkaApkDownloader.snapshot());
            }
            if (!foreground) stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(intent.getAction())) {
            if (!foreground) stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        RebekkaUpdateManifest pending = RebekkaApkDownloader.pendingServiceRelease(requestedSession);
        if (pending == null) {
            if (!foreground) stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        // Service promotion always precedes the actual network task. No serialized release can resurrect it.
        // A rapid Cancel/Retry can reuse this Service before its old onDestroy callback.
        if (listener != null) { RebekkaApkDownloader.removeListener(listener); listener = null; }
        main.removeCallbacks(deferredProgress);
        main.removeCallbacks(safetyDeadline);
        releaseWakeLock();
        sessionId = requestedSession;
        release = pending;
        terminalHandled = false;
        latest = RebekkaApkDownloader.snapshot();
        try {
            ensureChannel();
            Notification first = notification(latest, true);
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(NOTIFICATION_ID, first);
            foreground = true;
            acquireWakeLock();
            main.removeCallbacks(safetyDeadline);
            main.postDelayed(safetyDeadline, 65 * 60 * 1000L);
            listener = this::onDownloadChanged;
            RebekkaApkDownloader.addListener(listener);
            if (!RebekkaApkDownloader.beginForegroundSession(sessionId)) {
                RebekkaApkDownloader.failSession(sessionId, "foreground_service_start_failed");
                finishTerminal(RebekkaApkDownloader.snapshot());
            }
        } catch (Exception unavailable) {
            RebekkaApkDownloader.failSession(sessionId, "foreground_service_start_failed");
            finishTerminal(RebekkaApkDownloader.snapshot());
        }
        return START_NOT_STICKY;
    }

    private void ensureChannel() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) throw new IllegalStateException("Notifications unavailable");
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return; // Never undo a user's disabled channel.
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                tr("Обновления Rebekka", "Rebekka updates"), NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(tr("Состояние загрузки обновлений приложения", "App update download status"));
        channel.setSound(null, null);
        channel.enableVibration(false);
        channel.enableLights(false);
        channel.setShowBadge(false);
        channel.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        manager.createNotificationChannel(channel);
    }

    private void onDownloadChanged(RebekkaApkDownloader.Snapshot value) {
        if (terminalHandled || sessionId == null || !sessionId.equals(value.sessionId)) return;
        RebekkaApkDownloader.Snapshot previous = latest;
        latest = value;
        if (!value.isActive()) { finishTerminal(value); return; }
        boolean stateChanged = previous == null || previous.state != value.state;
        long elapsed = SystemClock.elapsedRealtime() - lastNotificationAt;
        if (stateChanged || elapsed >= 1000) publishProgress(value);
        else {
            main.removeCallbacks(deferredProgress);
            main.postDelayed(deferredProgress, Math.max(1, 1000 - elapsed));
        }
    }

    private void publishProgress(RebekkaApkDownloader.Snapshot value) {
        if (!foreground || terminalHandled || sessionId == null || !sessionId.equals(value.sessionId)) return;
        main.removeCallbacks(deferredProgress);
        try {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.notify(NOTIFICATION_ID, notification(value, true));
            lastNotificationAt = SystemClock.elapsedRealtime();
        } catch (Exception unavailable) { /* Transfer continues; UI reports actual notification permission state. */ }
    }

    private Notification notification(RebekkaApkDownloader.Snapshot value, boolean active) {
        boolean verifying = value.state == RebekkaApkDownloader.State.VERIFYING;
        boolean ready = value.state == RebekkaApkDownloader.State.READY;
        int percent = (int) Math.max(0, Math.min(100, value.downloadedBytes * 100 / release.sizeBytes));
        String bytes = String.format(Locale.US, "%.1f / %.1f MB", value.downloadedBytes / (1024.0 * 1024.0), release.sizeBytes / (1024.0 * 1024.0));
        String title = active ? (verifying ? tr("Проверяем обновление Rebekka", "Verifying Rebekka update") :
                tr("Обновление Rebekka · ", "Rebekka update · ") + percent + "%") :
                (ready ? tr("Обновление Rebekka готово", "Rebekka update is ready") : tr("Не удалось загрузить обновление Rebekka", "Rebekka update could not be downloaded"));
        String text = active ? bytes : (ready ? tr("Нажми, чтобы открыть Rebekka и установить обновление", "Tap to open Rebekka and install the update") :
                tr("Нажми, чтобы открыть Rebekka и повторить загрузку", "Tap to open Rebekka and retry downloading"));
        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.rebekka_ota_notification).setContentTitle(title).setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text)).setContentIntent(contentIntent())
                .setCategory(active ? Notification.CATEGORY_PROGRESS : Notification.CATEGORY_STATUS)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setOnlyAlertOnce(true)
                .setOngoing(active).setAutoCancel(!active).setLocalOnly(true).setShowWhen(false)
                .setColor(0xff9270be).setProgress(active ? 100 : 0, active ? percent : 0, active && verifying);
        if (Build.VERSION.SDK_INT >= 31) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        if (active) builder.addAction(new Notification.Action.Builder(R.drawable.msg_cancel,
                tr("Отменить загрузку", "Cancel download"), cancelIntent()).build());
        return builder.build();
    }

    private PendingIntent contentIntent() {
        Intent intent = new Intent(this, LaunchActivity.class).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(RebekkaApkDownloader.EXTRA_OPEN_OTA_STATUS, true);
        return PendingIntent.getActivity(this, NOTIFICATION_ID, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private PendingIntent cancelIntent() {
        Intent intent = new Intent(this, RebekkaApkDownloadService.class).setAction(ACTION_CANCEL)
                .setData(Uri.parse("rebekka-ota://cancel/" + sessionId)).putExtra(EXTRA_SESSION, sessionId);
        return PendingIntent.getService(this, NOTIFICATION_ID, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void finishTerminal(RebekkaApkDownloader.Snapshot value) {
        if (terminalHandled || sessionId == null || !sessionId.equals(value.sessionId) || value.isActive()) return;
        terminalHandled = true;
        latest = value;
        main.removeCallbacks(deferredProgress);
        main.removeCallbacks(safetyDeadline);
        if (listener != null) { RebekkaApkDownloader.removeListener(listener); listener = null; }
        releaseWakeLock();
        boolean retain = value.state == RebekkaApkDownloader.State.READY || value.state == RebekkaApkDownloader.State.FAILED;
        try {
            if (foreground) stopForeground(retain ? STOP_FOREGROUND_DETACH : STOP_FOREGROUND_REMOVE);
            foreground = false;
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                if (retain) manager.notify(NOTIFICATION_ID, notification(value, false));
                else manager.cancel(NOTIFICATION_ID);
            }
        } catch (Exception unavailable) { foreground = false; }
        // A newer onStartCommand queued by Retry must not be stopped by this older completion.
        stopSelfResult(latestStartId);
    }

    private void acquireWakeLock() {
        releaseWakeLock();
        PowerManager power = getSystemService(PowerManager.class);
        if (power == null) return;
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, getPackageName() + ":ota-download");
        wakeLock.setReferenceCounted(false);
        // Transfer has two bounded 30-minute attempts; this lock never survives terminal cleanup.
        wakeLock.acquire(70 * 60 * 1000L);
    }

    private void releaseWakeLock() {
        try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); }
        catch (RuntimeException ignored) { }
        wakeLock = null;
    }

    /** Android 15's shared dataSync six-hour budget may expire due to other app services too. */
    @Override public void onTimeout(int startId, int fgsType) {
        RebekkaApkDownloader.failSession(sessionId, "foreground_service_timeout");
        finishTerminal(RebekkaApkDownloader.snapshot());
        releaseWakeLock();
        // Stop immediately; never wait for a DNS/socket/hash worker to observe cancellation.
        stopSelf();
    }

    @Override public void onDestroy() {
        main.removeCallbacks(deferredProgress);
        main.removeCallbacks(safetyDeadline);
        if (listener != null) { RebekkaApkDownloader.removeListener(listener); listener = null; }
        if (!terminalHandled && sessionId != null) {
            RebekkaApkDownloader.failSession(sessionId, "foreground_service_stopped");
            finishTerminal(RebekkaApkDownloader.snapshot());
        }
        releaseWakeLock();
        super.onDestroy();
    }

    private static String tr(String ru, String en) {
        try {
            String language = LocaleController.getInstance().getCurrentLocale().getLanguage();
            return "ru".equals(language) || "uk".equals(language) || "be".equals(language) ? ru : en;
        } catch (Exception unavailable) { return en; }
    }
}
