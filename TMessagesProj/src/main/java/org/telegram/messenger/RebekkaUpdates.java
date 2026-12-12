package org.telegram.messenger;

import android.app.Activity;
import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.SystemClock;
import android.widget.Toast;

import org.telegram.messenger.rebekka.RebekkaUpdateManifest;
import org.telegram.messenger.rebekka.RebekkaUpdateTransport;
import org.telegram.messenger.rebekka.RebekkaApkDownloader;
import org.telegram.messenger.voip.VoIPService;
import org.telegram.ui.Components.RebekkaMessageSheet;
import org.telegram.ui.Components.RebekkaUpdateDownloadSheet;
import org.telegram.ui.LaunchActivity;
import org.telegram.ui.VoIPFragment;

import java.lang.ref.WeakReference;
import java.util.Locale;

/** Optional release prompt. Update checks never enroll accounts or silently download/install APKs. */
public final class RebekkaUpdates {
    private static WeakReference<Activity> resumedActivity = new WeakReference<>(null);
    private static WeakReference<RebekkaMessageSheet> updateDialog = new WeakReference<>(null);
    private static WeakReference<RebekkaUpdateDownloadSheet> downloadDialog = new WeakReference<>(null);
    private static RebekkaApkDownloader.Listener downloadListener;
    private static boolean installPermissionNeeded;
    private static boolean inFlight;
    private static RebekkaUpdateManifest pendingRelease;
    private static long shownThisLaunch;
    private static long postponedDownloadVersion;
    private static long pausedAt;
    private static boolean installerHandoff;
    private static boolean launcherResetPending;
    private static boolean cacheLoaded;
    private static boolean notificationOpenPending;
    private static boolean privateCheckPending;
    private static PendingDownloadStart permissionStart;
    private static final int DOWNLOAD_NOTIFICATION_PERMISSION = 49273;
    private static final long DOWNLOAD_PERMISSION_TIMEOUT_MS = 30000;
    private static final long NEW_FOREGROUND_SESSION_MS = 120000;
    private static final Runnable AUTOMATIC_CHECK = () -> check(resumedActivity.get(), false);
    private static final Runnable FINISH_PERMISSION_START = RebekkaUpdates::finishPermissionStart;
    private static final Runnable EXPIRE_PERMISSION_START = () -> clearPermissionStart();
    private static final NotificationCenter.NotificationCenterDelegate PERMISSION_OBSERVER = (id, account, args) -> {
        if (id != NotificationCenter.onRequestPermissionResultReceived || permissionStart == null || args.length < 2
                || !(args[0] instanceof Integer) || (Integer) args[0] != DOWNLOAD_NOTIFICATION_PERMISSION
                || !(args[1] instanceof String[])) return;
        for (String permission : (String[]) args[1]) {
            if (Manifest.permission.POST_NOTIFICATIONS.equals(permission)) {
                permissionStart.answered = true;
                NotificationCenter.getGlobalInstance().removeObserver(RebekkaUpdates.PERMISSION_OBSERVER,
                        NotificationCenter.onRequestPermissionResultReceived);
                AndroidUtilities.runOnUIThread(FINISH_PERMISSION_START, 200);
                return;
            }
        }
    };

    private static final class PendingDownloadStart {
        final WeakReference<Activity> owner;
        final RebekkaUpdateManifest release;
        final long expiresAt = SystemClock.elapsedRealtime() + DOWNLOAD_PERMISSION_TIMEOUT_MS;
        boolean answered;
        PendingDownloadStart(Activity activity, RebekkaUpdateManifest release) {
            owner = new WeakReference<>(activity);
            this.release = release;
        }
    }

    private RebekkaUpdates() { }

    static void onPrivateAccessChanged() {
        privateCheckPending = true;
        if (pendingRelease != null && pendingRelease.isPrivate()) {
            pendingRelease = null;
            RebekkaMessageSheet dialog = updateDialog.get();
            if (dialog != null && dialog.isShowing()) dialog.dismiss();
        }
        AndroidUtilities.cancelRunOnUIThread(AUTOMATIC_CHECK);
        if (resumedActivity.get() != null) AndroidUtilities.runOnUIThread(AUTOMATIC_CHECK, 1000);
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("rebekka_updates_v1", Context.MODE_PRIVATE);
    }

    /** Foreground only; wait until startup, passcode and privacy screens have settled. */
    public static void onAppResumed(Activity activity) {
        // A launcher intent is a new visit. A short lifecycle bounce, permission dialog or
        // our explicit installer/settings handoff is not. Returning never auto-installs.
        long now = SystemClock.elapsedRealtime();
        if (launcherResetPending || (!installerHandoff && pausedAt > 0 && now - pausedAt >= NEW_FOREGROUND_SESSION_MS)) {
            shownThisLaunch = 0;
            postponedDownloadVersion = 0;
        }
        launcherResetPending = false;
        installerHandoff = false;
        pausedAt = 0;
        resumedActivity = new WeakReference<>(activity);
        AndroidUtilities.cancelRunOnUIThread(AUTOMATIC_CHECK);
        AndroidUtilities.runOnUIThread(AUTOMATIC_CHECK, 3000);
        if (permissionStart != null && permissionStart.answered) AndroidUtilities.runOnUIThread(FINISH_PERMISSION_START, 250);
    }

    public static void onAppPaused(Activity activity) {
        boolean wasResumed = resumedActivity.get() == activity;
        if (wasResumed) {
            pausedAt = SystemClock.elapsedRealtime();
            resumedActivity.clear();
            AndroidUtilities.cancelRunOnUIThread(AUTOMATIC_CHECK);
        }
        RebekkaMessageSheet dialog = updateDialog.get();
        if (wasResumed && dialog != null && dialog.isShowing()) {
            // No presentation/video survives background, lock or a call screen. The bounded
            // release cache remains available for the next launcher visit.
            dialog.dismiss();
        }
        RebekkaUpdateDownloadSheet download = downloadDialog.get();
        if (wasResumed && download != null) download.dismiss();
        else if (wasResumed) releaseDownloadUi();
    }

    /** Called only for a fresh MAIN/LAUNCHER intent, not links, shares or installer return. */
    public static void onLauncherIntent(Intent intent) {
        if (intent != null && intent.getBooleanExtra(RebekkaApkDownloader.EXTRA_OPEN_OTA_STATUS, false)) {
            intent.removeExtra(RebekkaApkDownloader.EXTRA_OPEN_OTA_STATUS);
            postponedDownloadVersion = 0;
            notificationOpenPending = true;
            if (resumedActivity.get() != null) AndroidUtilities.runOnUIThread(AUTOMATIC_CHECK, 450);
        }
        if (intent != null && Intent.ACTION_MAIN.equals(intent.getAction())
                && intent.hasCategory(Intent.CATEGORY_LAUNCHER) && resumedActivity.get() == null) {
            launcherResetPending = true;
        }
    }

    public static void checkManually(Activity activity) {
        postponedDownloadVersion = 0;
        check(activity, true);
    }

    private static boolean canShow(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()
                || ApplicationLoader.mainInterfacePaused || SharedConfig.appLocked || SharedConfig.isWaitingForPasscodeEnter
                || !RebekkaAutomaticServices.hasAcceptedPrivacy() || VoIPService.getSharedInstance() != null
                || VoIPFragment.getInstance() != null || !activity.hasWindowFocus()) return false;
        RebekkaMessageSheet dialog = updateDialog.get();
        if ((dialog != null && dialog.isShowing()) || RebekkaMessageSheet.isAnyShowing()) return false;
        return activity instanceof LaunchActivity && ((LaunchActivity) activity).canShowRebekkaUpdatePrompt();
    }

    private static long installedVersion(Activity activity) {
        try {
            if (!RebekkaUpdateManifest.PACKAGE_NAME.equals(activity.getPackageName())) return 0;
            PackageInfo info = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
        } catch (Exception ignored) { return 0; }
    }

    private static void check(Activity activity, boolean manual) {
        if (!canShow(activity)) {
            if (manual && activity != null && !activity.isFinishing()) toast(activity, tr("Проверка доступна после закрытия звонка или защитного экрана", "Close the call or protected screen to check for updates"));
            if (!manual && activity != null && resumedActivity.get() == activity
                    && !activity.isFinishing() && !ApplicationLoader.mainInterfacePaused) {
                AndroidUtilities.cancelRunOnUIThread(AUTOMATIC_CHECK);
                AndroidUtilities.runOnUIThread(AUTOMATIC_CHECK, 5000);
            }
            return;
        }
        if (notificationOpenPending) {
            manual = true;
            notificationOpenPending = false;
            postponedDownloadVersion = 0;
        }
        try {
            RebekkaApkDownloader.Snapshot download = RebekkaApkDownloader.snapshot();
            if (download.release != null && (manual || download.isActive() || download.state == RebekkaApkDownloader.State.READY)
                    && download.release.versionCode > installedVersion(activity) && RebekkaPrivateUpdates.isAllowed(download.release)) {
                // Later hides presentation, not the transfer. A periodic check must not
                // immediately undo that explicit choice during the same visit.
                if (manual || postponedDownloadVersion != download.release.versionCode) presentDownload(activity, download.release);
                return;
            }
            if (!cacheLoaded) {
                cacheLoaded = true;
                String cached = prefs().getString("cached_release", null);
                if (cached != null) {
                    try { pendingRelease = RebekkaUpdateManifest.parse(cached); if (pendingRelease.isPrivate()) pendingRelease = null; }
                    catch (Exception invalid) { prefs().edit().remove("cached_release").apply(); }
                }
            }
            long now = System.currentTimeMillis();
            boolean due = privateCheckPending || RebekkaUpdateManifest.checkDue(prefs().getLong("next_check_at", 0), now);
            if (!manual && !due && pendingRelease != null && presentRelease(activity, pendingRelease, false)) {
                return;
            }
            if (inFlight) {
                if (manual) toast(activity, tr("Проверяем обновления…", "Checking for updates…"));
                return;
            }
            if (!manual && !due) return;
            prefs().edit().putLong("next_check_at", now + RebekkaUpdateManifest.RETRY_INTERVAL_MS).apply();
            inFlight = true;
            privateCheckPending = false;
            WeakReference<Activity> reference = new WeakReference<>(activity);
            if (manual) toast(activity, tr("Проверяем обновления…", "Checking for updates…"));
            final boolean manualRequest = manual;
            RebekkaUpdateTransport.request(release -> RebekkaPrivateUpdates.request(personal -> {
                RebekkaUpdateManifest candidate = personal != null && personal.versionCode > installedVersionSafe(reference.get())
                        && (release == null || personal.versionCode >= release.versionCode) ? personal : release;
                AndroidUtilities.runOnUIThread(() -> finishCheck(reference.get(), candidate, manualRequest));
            }));
        } catch (Exception ignored) {
            inFlight = false;
            if (manual) toast(activity, tr("Не удалось проверить обновления. Попробуй позже.", "Could not check for updates. Try again later."));
        }
    }

    /** Shared network-completion path; a response never bypasses the current foreground/call/lock checks. */
    private static void finishCheck(Activity activity, RebekkaUpdateManifest release, boolean manual) {
        inFlight = false;
        try {
            if (release != null && RebekkaPrivateUpdates.isAllowed(release)) {
                pendingRelease = release;
                SharedPreferences.Editor edit = prefs().edit().putLong("next_check_at", System.currentTimeMillis() + RebekkaUpdateManifest.CHECK_INTERVAL_MS);
                if (!release.isPrivate()) edit.putString("cached_release", release.toJson());
                edit.apply();
            }
            if (!canShow(activity)) {
                if (release != null) pendingRelease = release;
                return;
            }
            if (release == null) {
                if (manual) toast(activity, tr("Не удалось проверить обновления. Попробуй позже.", "Could not check for updates. Try again later."));
                // A failed refresh must not hide an already validated pending update.
                if (pendingRelease != null) presentRelease(activity, pendingRelease, manual);
            } else if (!presentRelease(activity, release, manual) && manual) {
                toast(activity, tr("Установлена актуальная версия Rebekka", "Rebekka is up to date"));
            }
        } catch (Exception ignored) { }
    }

    private static boolean presentRelease(Activity activity, RebekkaUpdateManifest release, boolean manual) {
        if (!RebekkaPrivateUpdates.isAllowed(release)) return false;
        RebekkaApkDownloader.Snapshot download = RebekkaApkDownloader.snapshot();
        if (RebekkaApkDownloader.matches(download, release)
                && (download.isActive() || download.state == RebekkaApkDownloader.State.READY)) {
            if (!manual && postponedDownloadVersion == release.versionCode) return true;
            return presentDownload(activity, release);
        }
        if (!canShow(activity) || !RebekkaUpdateManifest.shouldPrompt(release.versionCode,
                installedVersion(activity), shownThisLaunch, manual)) return false;
        RebekkaMessageSheet dialog = createUpdateDialog(activity, release);
        updateDialog = new WeakReference<>(dialog);
        dialog.show();
        shownThisLaunch = release.versionCode;
        return true;
    }

    /** Purely constructs the native preview; no network, download or install until an explicit tap. */
    public static RebekkaMessageSheet createUpdateDialog(Activity activity, RebekkaUpdateManifest release) {
        String label = release.isPrivate() ? release.customTitle : "Rebekka";
        String message = tr("Доступна ", "Available: ") + label + " " + release.versionName
                + tr("\n\nЧто нового\n", " is available\n\nWhat's new\n") + release.changelog
                + "\n\n" + String.format(Locale.US, "%.1f MB", release.sizeBytes / (1024.0 * 1024.0))
                + tr(" · Загрузится прямо в Rebekka. Перед установкой проверим файл и подпись. Установку подтверждаешь ты; данные приложения сохраняются.",
                        " · Downloads directly in Rebekka. We verify the file and signature before you confirm installation. Your app data stays in place.");
        RebekkaMessageSheet.Media media = release.media == null ? null : new RebekkaMessageSheet.Media(
                release.media.url, release.media.mime, release.media.sizeBytes, java.util.Collections.emptyMap());
        return new RebekkaMessageSheet(activity, release.isPrivate() ? release.customTitle : tr("Обновите Rebekka", "Update Rebekka"), message,
                media, tr("Обновить", "Update"), () -> beginDownload(activity, release),
                tr("Позже", "Later"), null, false);
    }

    private static long installedVersionSafe(Activity activity) { return activity == null ? Long.MAX_VALUE : installedVersion(activity); }

    private static void beginDownload(Activity activity, RebekkaUpdateManifest release) {
        WeakReference<Activity> owner = new WeakReference<>(activity);
        // The release sheet dismisses before this action. Wait for its native close animation.
        AndroidUtilities.runOnUIThread(() -> {
            Activity target = owner.get();
            if (resumedActivity.get() != target || !canShow(target)) return;
            installPermissionNeeded = false;
            postponedDownloadVersion = 0;
            startDownloadFromUser(target, release);
        }, 450);
    }

    private static void startDownloadFromUser(Activity activity, RebekkaUpdateManifest release) {
        if (resumedActivity.get() != activity || !canShow(activity)) return;
        if (Build.VERSION.SDK_INT >= 33
                && RebekkaApkDownloader.notificationAvailability(activity) == RebekkaApkDownloader.NotificationAvailability.POST_PERMISSION_REQUIRED
                && !prefs().getBoolean("download_notification_permission_asked", false)) {
            clearPermissionStart();
            permissionStart = new PendingDownloadStart(activity, release);
            NotificationCenter.getGlobalInstance().addObserver(PERMISSION_OBSERVER, NotificationCenter.onRequestPermissionResultReceived);
            AndroidUtilities.runOnUIThread(EXPIRE_PERMISSION_START, DOWNLOAD_PERMISSION_TIMEOUT_MS);
            prefs().edit().putBoolean("download_notification_permission_asked", true).apply();
            try {
                activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, DOWNLOAD_NOTIFICATION_PERMISSION);
                return;
            } catch (Exception unavailable) {
                // This permission governs notification visibility, never permission to
                // download the update that the user has already explicitly requested.
                clearPermissionStart();
            }
        }
        startDownloadWithNotificationState(activity, release);
    }

    private static void finishPermissionStart() {
        PendingDownloadStart pending = permissionStart;
        if (pending == null || !pending.answered) return;
        Activity activity = pending.owner.get();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()
                || SystemClock.elapsedRealtime() >= pending.expiresAt || SharedConfig.appLocked
                || SharedConfig.isWaitingForPasscodeEnter || VoIPService.getSharedInstance() != null
                || VoIPFragment.getInstance() != null || !RebekkaAutomaticServices.hasAcceptedPrivacy()) {
            clearPermissionStart();
            return;
        }
        // Android may deliver the result immediately before onResume/window focus.
        // Keep only this short-lived explicit request; never start while backgrounded.
        if (resumedActivity.get() != activity || !canShow(activity)) {
            AndroidUtilities.runOnUIThread(FINISH_PERMISSION_START, 250);
            return;
        }
        RebekkaUpdateManifest release = pending.release;
        clearPermissionStart();
        startDownloadWithNotificationState(activity, release);
    }

    private static void clearPermissionStart() {
        permissionStart = null;
        NotificationCenter.getGlobalInstance().removeObserver(PERMISSION_OBSERVER, NotificationCenter.onRequestPermissionResultReceived);
        AndroidUtilities.cancelRunOnUIThread(FINISH_PERMISSION_START);
        AndroidUtilities.cancelRunOnUIThread(EXPIRE_PERMISSION_START);
    }

    private static void startDownloadWithNotificationState(Activity activity, RebekkaUpdateManifest release) {
        boolean notificationsHidden = RebekkaApkDownloader.notificationAvailability(activity) != RebekkaApkDownloader.NotificationAvailability.VISIBLE;
        RebekkaApkDownloader.StartResult result = RebekkaApkDownloader.requestStartFromUser(activity, release, notificationsHidden);
        if (result == RebekkaApkDownloader.StartResult.START_REQUESTED
                || result == RebekkaApkDownloader.StartResult.START_REQUESTED_NOTIFICATIONS_HIDDEN
                || result == RebekkaApkDownloader.StartResult.ALREADY_RUNNING || result == RebekkaApkDownloader.StartResult.READY) {
            if (result == RebekkaApkDownloader.StartResult.START_REQUESTED_NOTIFICATIONS_HIDDEN) {
                toast(activity, tr("Уведомления выключены. Ход загрузки виден в Rebekka.", "Notifications are off. View download progress inside Rebekka."));
            }
            presentDownload(activity, release);
        } else if (result == RebekkaApkDownloader.StartResult.NOT_FOREGROUND) {
            toast(activity, tr("Открой Rebekka и повтори загрузку", "Open Rebekka and retry the download"));
        } else {
            toast(activity, tr("Не удалось начать загрузку. Попробуй ещё раз.", "Could not start the download. Try again."));
        }
    }

    private static boolean presentDownload(Activity activity, RebekkaUpdateManifest release) {
        if (!canShow(activity)) return false;
        RebekkaUpdateDownloadSheet dialog = new RebekkaUpdateDownloadSheet(activity,
                tr("Обновление Rebekka", "Rebekka update"), RebekkaUpdates::releaseDownloadUi, () -> {
                    postponedDownloadVersion = release.versionCode;
                    AndroidUtilities.cancelRunOnUIThread(AUTOMATIC_CHECK);
                });
        downloadDialog = new WeakReference<>(dialog);
        WeakReference<Activity> owner = new WeakReference<>(activity);
        WeakReference<RebekkaUpdateDownloadSheet> sheet = new WeakReference<>(dialog);
        dialog.show();
        if (!dialog.isShowing()) { releaseDownloadUi(); return false; }
        downloadListener = value -> {
            RebekkaUpdateDownloadSheet currentSheet = sheet.get();
            Activity target = owner.get();
            if (currentSheet == null || downloadDialog.get() != currentSheet || !currentSheet.isShowing()) return;
            if (target == null || target != resumedActivity.get() || target.isFinishing() || target.isDestroyed()
                    || ApplicationLoader.mainInterfacePaused || SharedConfig.appLocked || SharedConfig.isWaitingForPasscodeEnter
                    || !RebekkaAutomaticServices.hasAcceptedPrivacy() || VoIPService.getSharedInstance() != null || VoIPFragment.getInstance() != null) {
                currentSheet.dismiss();
                return;
            }
            renderDownload(currentSheet, target, release, value);
        };
        RebekkaApkDownloader.addListener(downloadListener);
        shownThisLaunch = release.versionCode;
        return true;
    }

    private static void releaseDownloadUi() {
        if (downloadListener != null) RebekkaApkDownloader.removeListener(downloadListener);
        downloadListener = null;
        downloadDialog.clear();
    }

    private static void renderDownload(RebekkaUpdateDownloadSheet dialog, Activity activity,
                                       RebekkaUpdateManifest release, RebekkaApkDownloader.Snapshot value) {
        if (!RebekkaApkDownloader.matches(value, release)) {
            dialog.dismiss();
            return;
        }
        int percent = (int) (value.downloadedBytes * 100 / release.sizeBytes);
        String size = String.format(Locale.US, "%.1f / %.1f MB", value.downloadedBytes / (1024.0 * 1024.0), release.sizeBytes / (1024.0 * 1024.0));
        if (value.state == RebekkaApkDownloader.State.DOWNLOADING) {
            boolean visibleNotification = RebekkaApkDownloader.notificationAvailability(activity) == RebekkaApkDownloader.NotificationAvailability.VISIBLE;
            dialog.render(tr("Загрузка обновления · ", "Downloading update · ") + percent + "%",
                    size + tr("\n«Позже» скроет окно, не отменяя загрузку. «Отменить» остановит её с сохранением скачанной части.",
                            "\nLater hides this window without cancelling. Cancel stops the transfer and keeps the downloaded bytes.")
                            + (visibleNotification ? tr("\nХод загрузки также виден в уведомлении.", "\nProgress is also shown in a notification.")
                            : tr("\nУведомления выключены — ход загрузки виден только в Rebekka.", "\nNotifications are off: progress is visible only inside Rebekka.")),
                    percent, false, tr("Отменить", "Cancel"), RebekkaApkDownloader::cancel, true);
        } else if (value.state == RebekkaApkDownloader.State.VERIFYING) {
            dialog.render(tr("Проверяем обновление…", "Verifying update…"),
                    tr("Проверяем целостность APK, версию и подпись Rebekka.", "Checking APK integrity, version and Rebekka signature."),
                    100, true, tr("Проверяем…", "Verifying…"), null, false);
        } else if (value.state == RebekkaApkDownloader.State.READY) {
            boolean permission = installPermissionNeeded && !activity.getPackageManager().canRequestPackageInstalls();
            dialog.render(permission ? tr("Разреши установку обновлений", "Allow update installation") : tr("Обновление готово", "Update is ready"),
                    permission ? tr("Android просит один раз разрешить установку из Rebekka. После настроек нажми «Установить» ещё раз.",
                            "Android needs permission to install from Rebekka. Return from Settings and tap Install again.") :
                            tr("Файл и подпись проверены. Откроется стандартная установка Android; приложение удалять не нужно.",
                                    "File and signature verified. Android's installer will open; do not uninstall the app."),
                    100, false, permission ? tr("Разрешить установку", "Allow installation") : tr("Установить", "Install"),
                    () -> { dialog.dismiss(); if (permission) openInstallPermission(activity); else requestInstall(activity, release); }, true);
        } else {
            boolean cancelled = value.state == RebekkaApkDownloader.State.CANCELLED;
            dialog.render(cancelled ? tr("Загрузка отменена", "Download cancelled") : tr("Не удалось загрузить обновление", "Could not download update"),
                    size + (cancelled ? tr("\nСкачанная часть сохранена. Можно продолжить.", "\nDownloaded bytes were kept. You can resume.") :
                            tr("\nПроверь интернет и попробуй ещё раз. Непроверенный APK не устанавливается.", "\nCheck your connection and retry. An unverified APK is never installed.")),
                    percent, false, cancelled ? tr("Продолжить", "Resume") : tr("Повторить", "Retry"),
                    () -> { dialog.dismiss(); beginDownload(activity, release); }, true);
        }
    }

    private static void requestInstall(Activity activity, RebekkaUpdateManifest release) {
        WeakReference<Activity> owner = new WeakReference<>(activity);
        AndroidUtilities.runOnUIThread(() -> {
            Activity target = owner.get();
            if (resumedActivity.get() != target || !canShow(target)) return;
            installerHandoff = true;
            RebekkaApkDownloader.install(target, release, result -> {
                Activity currentActivity = owner.get();
                if (result == RebekkaApkDownloader.InstallResult.STARTED) return;
                installerHandoff = false;
                if (currentActivity == null || resumedActivity.get() != currentActivity || !canShow(currentActivity)) return;
                if (result == RebekkaApkDownloader.InstallResult.PERMISSION_REQUIRED) {
                    installPermissionNeeded = true;
                    presentDownload(currentActivity, release);
                } else {
                    toast(currentActivity, tr("Не удалось открыть установку. Проверь файл повторной загрузкой.", "Could not open installation. Retry downloading the file."));
                    presentDownload(currentActivity, release);
                }
            });
        }, 450);
    }

    private static void openInstallPermission(Activity activity) {
        WeakReference<Activity> owner = new WeakReference<>(activity);
        AndroidUtilities.runOnUIThread(() -> {
            Activity target = owner.get();
            if (resumedActivity.get() != target || !canShow(target)) return;
            try {
                installerHandoff = true;
                target.startActivity(RebekkaApkDownloader.buildPermissionIntent(target));
            } catch (Exception unavailable) {
                installerHandoff = false;
                toast(target, tr("Открой настройки Android и разреши установку из Rebekka", "Open Android Settings and allow installation from Rebekka"));
            }
        }, 450);
    }

    private static String tr(String ru, String en) {
        String language = LocaleController.getInstance().getCurrentLocale().getLanguage();
        return "ru".equals(language) || "uk".equals(language) || "be".equals(language) ? ru : en;
    }

    private static void toast(Activity activity, String text) { Toast.makeText(activity, text, Toast.LENGTH_SHORT).show(); }
}
