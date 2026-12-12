package org.telegram.messenger;

import java.util.concurrent.atomic.AtomicInteger;

/** Bounded local-only pipeline diagnostics. Never include keys, paths or identifiers. */
public final class RebekkaMediaRenderLog {
    private static final AtomicInteger remaining = new AtomicInteger(800);

    private RebekkaMediaRenderLog() { }

    public static void event(String state) {
        if (remaining.getAndDecrement() > 0) {
            android.util.Log.i("RebekkaMediaRender", state);
        }
    }
}
