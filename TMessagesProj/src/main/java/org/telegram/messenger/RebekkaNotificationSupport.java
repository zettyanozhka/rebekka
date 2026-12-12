package org.telegram.messenger;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.app.NotificationManagerCompat;

import org.telegram.messenger.rebekka.RebekkaNotificationPolicy;
import org.telegram.ui.ActionBar.AlertDialog;

/** Foreground delivery fallback and an explicit route to Android's notification controls. */
public final class RebekkaNotificationSupport {
    private RebekkaNotificationSupport() { }

    private static boolean option(int account, String name) {
        // Read the same files as MessagesController, without constructing it from
        // a ConnectionsManager constructor or from Application.onCreate.
        Context context = ApplicationLoader.applicationContext;
        if (context == null || !org.telegram.messenger.RebekkaAccountRegistry.contains(account)) return false;
        SharedPreferences local = context.getSharedPreferences(account == 0 ? "Notifications" : "Notifications" + account, Context.MODE_PRIVATE);
        SharedPreferences global = account == 0 ? local : context.getSharedPreferences("Notifications", Context.MODE_PRIVATE);
        return RebekkaNotificationPolicy.option(local.contains(name), local.getBoolean(name, true),
                global.contains(name), global.getBoolean(name, true));
    }

    public static boolean isKeepAliveEnabled(int account) { return option(account, "pushService"); }
    public static boolean isBackgroundConnectionEnabled(int account) { return option(account, "pushConnection"); }

    public static boolean shouldRunService() {
        if (ApplicationLoader.applicationContext == null) return false;
        for (int account : org.telegram.messenger.RebekkaAccountRegistry.iterationSlots()) {
            UserConfig config = UserConfig.getInstance(account);
            config.loadConfig();
            if (RebekkaNotificationPolicy.keepAlive(config.isClientActivated(), isKeepAliveEnabled(account))) return true;
        }
        return false;
    }

    public static AlertDialog createStatusDialog(Activity activity) {
        boolean allowed = NotificationManagerCompat.from(activity).areNotificationsEnabled();
        String status = tr("Уведомления Android: ", "Android notifications: ")
                + (allowed ? tr("разрешены", "allowed") : tr("выключены", "disabled"))
                + "\n" + tr("Фоновая доставка: ", "Background delivery: ")
                + (NotificationsService.isRunning() ? tr("служба работает", "service running") : tr("служба не запущена", "service not running"))
                + tr("\n\nДля доставки без Google Push Rebekka поддерживает соединение в фоне и показывает постоянное уведомление. В «Уведомления и звуки» доступны выключатели службы и фонового соединения.\n\nЕсли Android запрещает уведомления или ограничивает фон, разреши уведомления и работу в фоне в системных настройках. Экономия батареи, принудительная остановка и отсутствие сети всё ещё могут задерживать сообщения.",
                        "\n\nFor delivery without Google Push, Rebekka maintains a background connection and shows an ongoing notification. Keep-Alive Service and Background Connection can be disabled in Notifications and Sounds.\n\nIf Android blocks notifications or background activity, allow them in system settings. Battery restrictions, force-stop and an offline device can still delay messages.");
        return new AlertDialog.Builder(activity).setTitle(tr("Доставка уведомлений", "Notification delivery"))
                .setMessage(status)
                .setPositiveButton(tr("Уведомления Android", "Android notifications"), (dialog, which) -> {
                    Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName());
                    openSettings(activity, intent);
                })
                .setNeutralButton(tr("Настройки фона", "Background settings"), (dialog, which) ->
                        openSettings(activity, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + activity.getPackageName()))))
                .setNegativeButton(tr("Закрыть", "Close"), null).create();
    }

    private static void openSettings(Activity activity, Intent intent) {
        try { activity.startActivity(intent); }
        catch (Exception ignored) { Toast.makeText(activity, tr("Не удалось открыть настройки Android", "Could not open Android settings"), Toast.LENGTH_SHORT).show(); }
    }

    static String tr(String ru, String en) {
        String language = LocaleController.getInstance().getCurrentLocale().getLanguage();
        return "ru".equals(language) || "uk".equals(language) || "be".equals(language) ? ru : en;
    }
}
