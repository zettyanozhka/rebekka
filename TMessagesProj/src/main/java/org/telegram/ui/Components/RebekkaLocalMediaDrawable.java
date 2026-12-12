package org.telegram.ui.Components;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.view.View;

import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;

import java.io.File;

/** Per-view receiver; never shares a decoder across profiles/chats or retains an Activity globally. */
public final class RebekkaLocalMediaDrawable extends Drawable {
    private final ImageReceiver receiver;
    private final File file;
    private final int account;
    private boolean opened;
    private boolean released;
    private boolean attached;
    private boolean failed;
    private final String filter;
    public RebekkaLocalMediaDrawable(View parent, File file, int account) {
        this.file = file; this.account = account;
        receiver = new ImageReceiver(parent);
        receiver.setCurrentAccount(account);
        receiver.setAllowStartAnimation(false);
        receiver.setCrossfadeWithOldImage(false);
        int width = Math.max(1, parent.getWidth() > 0 ? parent.getWidth() : AndroidUtilities.displaySize.x);
        int height = Math.max(1, parent.getHeight() > 0 ? parent.getHeight() : AndroidUtilities.displaySize.y);
        double scale = Math.min(1d, Math.min(1920d / Math.max(width, height), Math.sqrt(2_073_600d / ((double) width * height))));
        float density = Math.max(.1f, AndroidUtilities.density);
        filter = Math.max(1, (int) Math.ceil(width * scale / density)) + "_" + Math.max(1, (int) Math.ceil(height * scale / density));
    }
    public void resume() {
        if (released || failed) return;
        try {
            if (!attached) {
                // Mark before calling: the receiver registers itself internally
                // before restoring its image; a partial attach must still detach
                // during the fail-safe path if restoration throws.
                attached = true;
                receiver.onAttachedToWindow();
            }
            if (!opened) {
                opened = true;
                // ImageLoader decodes on its bounded worker and shares its cache.
                // Never synchronously allocate a full 2560px bitmap on every chat
                // resume; photos and MP4s use the same existing async lifecycle.
                receiver.setImage(file.getAbsolutePath(), filter, null, file.getName().endsWith(".mp4") ? "mp4" : "jpg", file.length());
            }
            receiver.setAllowStartAnimation(true);
            receiver.startAnimation();
        } catch (RuntimeException | OutOfMemoryError error) { fail(error); }
    }
    private void fail(Throwable error) {
        failed = true;
        try { FileLog.e(error); } catch (RuntimeException | OutOfMemoryError ignored) { }
        // A broken local render must not bring the chat or startup down. Keep
        // the user's media/preferences intact so it can be replaced in settings.
        try { receiver.setAllowStartAnimation(false); receiver.stopAnimation(); } catch (RuntimeException | OutOfMemoryError ignored) { }
        try { if (attached) receiver.onDetachedFromWindow(); } catch (RuntimeException | OutOfMemoryError ignored) { }
        attached = false;
        try { receiver.setImageBitmap((Drawable) null); } catch (RuntimeException | OutOfMemoryError ignored) { }
    }
    public void pause() {
        if (released || failed) return;
        try {
            receiver.setAllowStartAnimation(false);
            receiver.stopAnimation();
            if (attached) { receiver.onDetachedFromWindow(); attached = false; }
        } catch (RuntimeException | OutOfMemoryError error) { fail(error); }
    }
    public void release() {
        if (released) return;
        pause();
        released = true;
        try {
            if (attached) receiver.onDetachedFromWindow();
            attached = false;
            receiver.setImageBitmap((Drawable) null);
        } catch (RuntimeException | OutOfMemoryError error) { fail(error); }
    }
    public File file() { return file; }
    @Override public void draw(Canvas canvas) {
        if (released || failed) return;
        try {
            receiver.setImageCoords(getBounds());
            receiver.draw(canvas);
        } catch (RuntimeException | OutOfMemoryError error) { fail(error); }
    }
    @Override public void setAlpha(int alpha) {
        if (!released && !failed) {
            try { receiver.setAlpha(alpha / 255f); }
            catch (RuntimeException | OutOfMemoryError error) { fail(error); }
        }
    }
    @Override public void setColorFilter(ColorFilter colorFilter) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
