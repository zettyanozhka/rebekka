package org.telegram.messenger.voip;

import android.content.Intent;
import android.media.AudioAttributes;
import android.net.Uri;
import android.os.Build;
import android.os.Vibrator;

/** Call-scoped PendingIntents and system-policy-aware background ringing. */
final class VoIPNotificationHelper {
    private VoIPNotificationHelper() { }

    static Intent identify(Intent intent, int account, long callId, long session) {
        intent.putExtra("currentAccount", account);
        intent.putExtra("call_id", callId);
        intent.putExtra("call_session", session);
        // Extras do not participate in PendingIntent identity. Keep a queued
        // action from an old call from being rewritten to target a newer call.
        intent.setData(new Uri.Builder().scheme("rebekka-call").authority("notification")
                .appendPath(Integer.toString(account)).appendPath(Long.toString(callId))
                .appendPath(Long.toString(session)).appendPath(intent.getAction()).build());
        return intent;
    }

    static boolean matches(Intent intent, int account, long callId, long session) {
        if (intent == null || !intent.hasExtra("currentAccount") || !intent.hasExtra("call_id")
                || intent.getIntExtra("currentAccount", -1) != account) return false;
        long receivedCallId = intent.getLongExtra("call_id", 0);
        long receivedSession = intent.getLongExtra("call_session", 0);
        if (session != 0 && receivedSession != 0) {
            // The first outgoing card precedes the server-assigned call ID.
            // Its End action remains valid only within this exact service.
            return receivedSession == session && (receivedCallId == callId || receivedCallId == 0);
        }
        // A pre-notification may hand off to the service with the same call ID.
        // ID-less outgoing setup, however, requires the service's own session.
        return callId != 0 && receivedCallId == callId;
    }

    static void vibrate(Vibrator vibrator, long duration) {
        if (vibrator == null) return;
        long[] pattern = new long[]{0, duration, 500};
        if (Build.VERSION.SDK_INT >= 21) {
            AudioAttributes attributes = new AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build();
            // UNKNOWN usage is foreground-only. Ringtone usage is allowed in
            // background while retaining Android's ringer/DND policy.
            vibrator.vibrate(pattern, 0, attributes);
        } else {
            vibrator.vibrate(pattern, 0);
        }
    }
}
