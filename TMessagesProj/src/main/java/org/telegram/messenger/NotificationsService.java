/*
 * This is the source code of Telegram for Android v. 1.3.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package org.telegram.messenger;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;

import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.LaunchActivity;

public class NotificationsService extends Service {
    public static final String CHANNEL_ID = "rebekka_message_delivery_v1";
    public static final int NOTIFICATION_ID = 0x524b4e;
    private static volatile boolean running;

    public static boolean isRunning() { return running; }

    @Override
    public void onCreate() {
        super.onCreate();
        // Promote before loading accounts/network: startForegroundService has a
        // short deadline even when postInitApplication takes a long time.
        try {
            Notification notification = buildForegroundNotification(this);
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
            running = true;
        } catch (Exception unavailable) {
            stopSelf();
            return;
        }
        ApplicationLoader.postInitApplication();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!running || !RebekkaNotificationSupport.shouldRunService()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        for (int account : org.telegram.messenger.RebekkaAccountRegistry.iterationSlots()) {
            if (!UserConfig.getInstance(account).isClientActivated()) continue;
            ConnectionsManager manager = ConnectionsManager.getInstance(account);
            manager.setPushConnectionEnabled(RebekkaNotificationSupport.isBackgroundConnectionEnabled(account));
            manager.resumeNetworkMaybe();
        }
        return START_STICKY;
    }

    /** No account identifiers, chat previews or private content in the keep-alive notification. */
    public static Notification buildForegroundNotification(Context context) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) throw new IllegalStateException("Notification service unavailable");
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                    RebekkaNotificationSupport.tr("Доставка сообщений", "Message delivery"), NotificationManager.IMPORTANCE_LOW);
            channel.setDescription(RebekkaNotificationSupport.tr("Фоновое получение сообщений Telegram без Google Push", "Background Telegram message delivery without Google Push"));
            channel.enableVibration(false);
            channel.setSound(null, null);
            channel.setShowBadge(false);
            // Reusing the same channel preserves the user's own system settings.
            manager.createNotificationChannel(channel);
        }
        Intent open = new Intent(context, LaunchActivity.class).setAction("app.rebekka.OPEN_MESSAGE_DELIVERY")
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content = PendingIntent.getActivity(context, NOTIFICATION_ID, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.notification)
                .setContentTitle("Rebekka")
                .setContentText(RebekkaNotificationSupport.tr("Ожидание новых сообщений", "Waiting for new messages"))
                .setCategory(NotificationCompat.CATEGORY_SERVICE).setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
                .setShowWhen(false).setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setContentIntent(content).build();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        running = false;
        stopForeground(true);
        super.onDestroy();
        // START_STICKY lets Android decide restarts. Do not fight user stop/opt-out
        // with self-broadcasts (the old receiver ignored that broadcast anyway).
    }
}
