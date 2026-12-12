package org.telegram.messenger;

import android.view.View;

/** Central gate for UI feedback, deliberately separate from notification/call vibration. */
public final class RebekkaHaptics {
    private RebekkaHaptics() { }
    public static boolean perform(View view, int feedback) {
        return RebekkaFeatures.haptics() && view != null && view.performHapticFeedback(feedback);
    }
    public static boolean perform(View view, int feedback, int flags) {
        return RebekkaFeatures.haptics() && view != null && view.performHapticFeedback(feedback, flags);
    }
}
