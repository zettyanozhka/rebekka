package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.VideoView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.rebekka.RebekkaUpdateManifest;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.URI;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Shared foreground-only presentation for releases and administrator notices.
 * Media is optional: a failed preview never hides the text or action buttons.
 */
public final class RebekkaMessageSheet extends BottomSheet {
    public static final class Media {
        public final String url, mime;
        public final long sizeBytes;
        public final Map<String, String> headers;
        public Media(String url, String mime, long sizeBytes, Map<String, String> headers) {
            this.url = url; this.mime = mime; this.sizeBytes = sizeBytes;
            this.headers = headers == null ? Collections.emptyMap() : Collections.unmodifiableMap(new HashMap<>(headers));
        }
    }

    private static WeakReference<BottomSheet> visible = new WeakReference<>(null);
    private static final okhttp3.OkHttpClient CLIENT = new okhttp3.OkHttpClient.Builder()
            .proxy(java.net.Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS).build();
    private final Media media;
    private ImageView image;
    private TextView mediaStatus;
    private VideoView video;
    private okhttp3.Call mediaCall;
    private Bitmap bitmap;
    private File videoFile;
    private volatile boolean released;
    private boolean interrupted;
    private final Runnable safetyTick = new Runnable() {
        @Override public void run() {
            if (released || !isShowing()) return;
            android.app.Activity owner = getOwnerActivity();
            if (owner == null || owner.isFinishing() || owner.isDestroyed()
                    || org.telegram.messenger.ApplicationLoader.mainInterfacePaused
                    || org.telegram.messenger.SharedConfig.appLocked || org.telegram.messenger.SharedConfig.isWaitingForPasscodeEnter
                    || org.telegram.messenger.voip.VoIPService.getSharedInstance() != null || org.telegram.ui.VoIPFragment.getInstance() != null) {
                interrupted = true; dismiss(); return;
            }
            AndroidUtilities.runOnUIThread(this, 500);
        }
    };

    public RebekkaMessageSheet(Context context, String title, String body, Media media,
                              String primaryLabel, Runnable primaryAction,
                              String secondaryLabel, Runnable secondaryAction) {
        this(context, title, body, media, primaryLabel, primaryAction, secondaryLabel, secondaryAction, true);
    }

    /** Updater prompts use Later; notices keep their existing explicit close control. */
    public RebekkaMessageSheet(Context context, String title, String body, Media media,
                              String primaryLabel, Runnable primaryAction,
                              String secondaryLabel, Runnable secondaryAction, boolean showClose) {
        super(context, false);
        if (context instanceof android.app.Activity) setOwnerActivity((android.app.Activity) context);
        this.media = validMedia(media) ? media : null;
        // Only an explicit close control may postpone/read a notice. A gesture
        // must not accidentally acknowledge it while scrolling its content.
        setCancelable(false);
        setCanceledOnTouchOutside(false);
        setCanDismissWithTouchOutside(false);
        setCanDismissWithSwipe(false);
        // BottomSheet has a separate nested-scroll dismissal path when ordinary
        // swipe dismissal is off. Disable that path too, not content scrolling.
        allowNestedScroll = false;
        setApplyTopPadding(false);
        setApplyBottomPadding(true);
        // Native BottomSheet provides gesture-safe insets, spring motion and dimming.
        setBackgroundColor(Theme.getColor(Theme.key_dialogBackground));
        LinearLayout root = new LinearLayout(context) {
            @Override protected void onMeasure(int width, int height) {
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(
                        compactContentHeight(this, MeasureSpec.getSize(height)), MeasureSpec.EXACTLY));
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(8), dp(20), dp(8));
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(dp(48));
        TextView heading = text(title, 20, Theme.getColor(Theme.key_dialogTextBlack));
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1f));
        if (showClose) header.addView(closeButton(context, this::dismiss), new LinearLayout.LayoutParams(dp(48), dp(48)));
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));
        ScrollView scroll = new ScrollView(context);
        scroll.setNestedScrollingEnabled(false);
        scroll.setFillViewport(false);
        scroll.setClipToPadding(false);
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(6), 0, dp(6));
        if (this.media != null) {
            FrameLayout preview = new FrameLayout(context);
            preview.setBackground(shape(Theme.getColor(Theme.key_dialogBackgroundGray), 20));
            preview.setClipToOutline(true);
            int previewHeight = Math.max(dp(88), Math.min(dp(132), (int) (AndroidUtilities.displaySize.y * .14f)));
            LinearLayout.LayoutParams previewLayout = new LinearLayout.LayoutParams(-1, previewHeight);
            previewLayout.bottomMargin = dp(10);
            content.addView(preview, previewLayout);
            mediaStatus = text("Загрузка медиа…", 14, Theme.getColor(Theme.key_dialogTextGray));
            mediaStatus.setGravity(Gravity.CENTER); mediaStatus.setPadding(dp(12), dp(8), dp(12), dp(8));
            preview.addView(mediaStatus, new FrameLayout.LayoutParams(-1, -1));
            if (this.media.mime.startsWith("image/")) {
                image = new ImageView(context);
                image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                image.setContentDescription("Изображение к сообщению");
                preview.addView(image, new FrameLayout.LayoutParams(-1, -1));
            } else {
                video = new VideoView(context);
                FrameLayout.LayoutParams videoLayout = new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER);
                preview.addView(video, videoLayout);
                Button play = button("▶  Смотреть видео", false);
                FrameLayout.LayoutParams playLayout = new FrameLayout.LayoutParams(-1, dp(52), Gravity.BOTTOM);
                playLayout.setMargins(dp(12), 0, dp(12), dp(12));
                preview.addView(play, playLayout);
                mediaStatus.setText("Видео");
                play.setOnClickListener(v -> {
                    play.setVisibility(View.GONE);
                    mediaStatus.setText("Загрузка видео…");
                    MediaController controls = new MediaController(context);
                    controls.setAnchorView(video); video.setMediaController(controls);
                    video.setOnPreparedListener(player -> {
                        if (released || !isShowing()) return;
                        mediaStatus.setVisibility(View.GONE);
                        if (getWindow() != null && getWindow().getDecorView().hasWindowFocus()
                                && !org.telegram.messenger.ApplicationLoader.mainInterfacePaused
                                && !org.telegram.messenger.SharedConfig.appLocked
                                && !org.telegram.messenger.SharedConfig.isWaitingForPasscodeEnter
                                && org.telegram.messenger.voip.VoIPService.getSharedInstance() == null
                                && org.telegram.ui.VoIPFragment.getInstance() == null) video.start();
                    });
                    video.setOnErrorListener((player, what, extra) -> {
                        mediaStatus.setText("Не удалось загрузить видео"); mediaStatus.setVisibility(View.VISIBLE);
                        play.setVisibility(View.VISIBLE); return true;
                    });
                    loadVideo(play);
                });
            }
        }
        TextView description = text(body, 16, Theme.getColor(Theme.key_dialogTextBlack));
        description.setLineSpacing(dp(4), 1f);
        description.setTextIsSelectable(true);
        content.addView(description, new LinearLayout.LayoutParams(-1, -2));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        LinearLayout.LayoutParams scrollLayout = new LinearLayout.LayoutParams(-1, -2, 1);
        root.addView(scroll, scrollLayout);
        if (primaryLabel != null) {
            Button primary = button(primaryLabel, true);
            primary.setTag("rebekka_sheet_primary");
            primary.setOnClickListener(v -> { dismiss(); if (primaryAction != null) primaryAction.run(); });
            if (secondaryLabel != null) {
                // Updater uses an explicit Later action; notices retain X by default.
                LinearLayout actions = new LinearLayout(context);
                actions.setOrientation(LinearLayout.HORIZONTAL);
                Button secondary = button(secondaryLabel, false);
                secondary.setTag("rebekka_sheet_secondary");
                secondary.setOnClickListener(v -> { dismiss(); if (secondaryAction != null) secondaryAction.run(); });
                LinearLayout.LayoutParams secondaryLayout = new LinearLayout.LayoutParams(0, -1, 1f);
                secondaryLayout.setMarginEnd(dp(8));
                actions.addView(secondary, secondaryLayout);
                actions.addView(primary, new LinearLayout.LayoutParams(0, -1, 1f));
                LinearLayout.LayoutParams actionLayout = new LinearLayout.LayoutParams(-1, dp(48));
                actionLayout.topMargin = dp(8); root.addView(actions, actionLayout);
            } else {
                LinearLayout.LayoutParams actionLayout = new LinearLayout.LayoutParams(-1, dp(48));
                actionLayout.topMargin = dp(8); root.addView(primary, actionLayout);
            }
        }
        setCustomView(root);
    }

    /** Shared with first-open disclosure: include native sheet padding in the 40% budget. */
    static int compactContentHeight(View content, int availableHeight) {
        int nativePadding = 0;
        if (content.getParent() instanceof View) {
            View parent = (View) content.getParent();
            nativePadding = parent.getPaddingTop() + parent.getPaddingBottom();
        }
        int cap = Math.max(1, (int) (AndroidUtilities.displaySize.y * .40f) - nativePadding);
        return Math.max(1, Math.min(availableHeight, cap));
    }

    public static boolean isAnyShowing() {
        BottomSheet sheet = visible.get();
        return sheet != null && sheet.isShowing();
    }

    /** One foreground slot shared by notices, release prompts and the in-app download sheet. */
    static boolean mayShow(BottomSheet candidate) {
        BottomSheet other = visible.get();
        return other == null || other == candidate || !other.isShowing();
    }

    static void markShowing(BottomSheet candidate) { visible = new WeakReference<>(candidate); }

    static void releaseShowing(BottomSheet candidate) {
        if (visible.get() == candidate) visible.clear();
    }

    @Override public void show() {
        if (!mayShow(this)) return;
        super.show();
        if (!isShowing()) return;
        markShowing(this);
        if (media != null && image != null) loadImage();
        AndroidUtilities.runOnUIThread(safetyTick, 500);
    }

    /** Never follow a redirect with a capability or send it to the download host. */
    private static boolean validMedia(Media value) {
        if (value == null || value.sizeBytes < 1 || value.sizeBytes > 25L * 1024 * 1024) return false;
        if (!("image/png".equals(value.mime) || "image/jpeg".equals(value.mime) || "image/webp".equals(value.mime) || "video/mp4".equals(value.mime))) return false;
        try {
            URI uri = new URI(value.url);
            if (!"https".equals(uri.getScheme()) || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) return false;
            boolean notice = "rebekka.zettiks.ru".equals(uri.getHost()) && uri.getPort() == -1
                    && uri.getRawPath().matches("/api/app/announcements/[a-f0-9-]{36}/media");
            boolean release = RebekkaUpdateManifest.isTrustedMediaUrl(value.url, value.mime);
            if (!notice && !release) return false;
            if (value.headers.isEmpty()) return release;
            return notice && value.headers.size() == 1 && value.headers.containsKey("Authorization")
                    && value.headers.get("Authorization").matches("Bearer [A-Za-z0-9_-]{32,128}");
        } catch (Exception ignored) { return false; }
    }

    private void loadImage() {
        okhttp3.Request.Builder request = new okhttp3.Request.Builder().url(media.url).header("Accept", media.mime);
        for (Map.Entry<String, String> entry : media.headers.entrySet()) request.header(entry.getKey(), entry.getValue());
        mediaCall = CLIENT.newCall(request.build());
        mediaCall.enqueue(new okhttp3.Callback() {
            @Override public void onFailure(okhttp3.Call call, java.io.IOException error) { imageResult(null); }
            @Override public void onResponse(okhttp3.Call call, okhttp3.Response response) {
                Bitmap result = null;
                try (okhttp3.Response value = response) {
                    if (!value.isSuccessful() || value.body() == null || !media.mime.equals(value.header("Content-Type", "").split(";", 2)[0])) throw new java.io.IOException();
                    if (value.body().contentLength() > 8 * 1024 * 1024) throw new java.io.IOException();
                    try (InputStream input = value.body().byteStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                        byte[] buffer = new byte[8192]; int count;
                        while ((count = input.read(buffer)) != -1) {
                            if (output.size() + count > 8 * 1024 * 1024) throw new java.io.IOException();
                            output.write(buffer, 0, count);
                        }
                        byte[] bytes = output.toByteArray();
                        BitmapFactory.Options bounds = new BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
                        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || (long) bounds.outWidth * bounds.outHeight > 16000000) throw new java.io.IOException();
                        BitmapFactory.Options options = new BitmapFactory.Options(); options.inSampleSize = 1;
                        while (bounds.outWidth / options.inSampleSize > 2048 || bounds.outHeight / options.inSampleSize > 2048) {
                            options.inSampleSize = options.inSampleSize < 2 ? 2 : options.inSampleSize * 2;
                        }
                        result = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                    }
                } catch (Exception ignored) { }
                imageResult(result);
            }
        });
    }

    private void imageResult(Bitmap result) {
        AndroidUtilities.runOnUIThread(() -> {
            if (released || !isShowing()) { if (result != null) result.recycle(); return; }
            if (result == null) { mediaStatus.setText("Не удалось загрузить изображение"); return; }
            bitmap = result; image.setImageBitmap(result); mediaStatus.setVisibility(View.GONE);
        });
    }

    /** Fetch with our bounded, no-redirect transport; the platform player sees only
     * a private local file, never an authenticated remote URL or bearer header. */
    private void loadVideo(Button play) {
        okhttp3.Request.Builder request = new okhttp3.Request.Builder().url(media.url).header("Accept", media.mime);
        for (Map.Entry<String, String> entry : media.headers.entrySet()) request.header(entry.getKey(), entry.getValue());
        mediaCall = CLIENT.newCall(request.build());
        mediaCall.enqueue(new okhttp3.Callback() {
            @Override public void onFailure(okhttp3.Call call, java.io.IOException error) { videoResult(null, play); }
            @Override public void onResponse(okhttp3.Call call, okhttp3.Response response) {
                File staged = null;
                try (okhttp3.Response value = response) {
                    if (!value.isSuccessful() || value.body() == null || !"video/mp4".equals(value.header("Content-Type", "").split(";", 2)[0])
                            || value.body().contentLength() > media.sizeBytes) throw new java.io.IOException();
                    staged = File.createTempFile("rebekka-notice-", ".mp4", getContext().getCacheDir());
                    try (InputStream input = value.body().byteStream(); FileOutputStream output = new FileOutputStream(staged)) {
                        byte[] buffer = new byte[8192]; int count; long length = 0;
                        while ((count = input.read(buffer)) != -1) {
                            length += count;
                            if (released || length > media.sizeBytes || length > 25L * 1024 * 1024) throw new java.io.IOException();
                            output.write(buffer, 0, count);
                        }
                        if (length != media.sizeBytes) throw new java.io.IOException();
                    }
                } catch (Exception ignored) {
                    if (staged != null) staged.delete(); staged = null;
                }
                videoResult(staged, play);
            }
        });
    }
    private void videoResult(File result, Button play) {
        AndroidUtilities.runOnUIThread(() -> {
            if (released || !isShowing()) { if (result != null) result.delete(); return; }
            if (result == null) {
                mediaStatus.setText("Не удалось загрузить видео"); mediaStatus.setVisibility(View.VISIBLE);
                play.setVisibility(View.VISIBLE); return;
            }
            if (videoFile != null) videoFile.delete();
            videoFile = result; video.setVideoURI(Uri.fromFile(result));
        });
    }

    @Override public void dismiss() { cleanupMedia(); super.dismiss(); }
    @Override public void dismissInternal() { cleanupMedia(); super.dismissInternal(); releaseShowing(this); }
    // Harden the actual BottomSheet gesture hooks as well as its configuration flags.
    @Override protected boolean canDismissWithTouchOutside() { return false; }
    @Override protected boolean canDismissWithSwipe() { return false; }
    @Override protected boolean canSwipeToBack(android.view.MotionEvent event) { return false; }
    @Override protected void onDismissWithTouchOutside() { /* Explicit controls only. */ }
    @Override public void cancel() { /* Android cancellation is not an explicit control. */ }
    @Override public void onBackPressed() { /* System Back is not acknowledgement or Later. */ }
    public boolean wasInterrupted() { return interrupted; }
    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus && video != null && video.isPlaying()) video.pause();
    }
    private void cleanupMedia() {
        if (released) return;
        released = true;
        AndroidUtilities.cancelRunOnUIThread(safetyTick);
        if (mediaCall != null) mediaCall.cancel();
        if (video != null) video.stopPlayback();
        if (videoFile != null) { videoFile.delete(); videoFile = null; }
        if (image != null) image.setImageDrawable(null);
        if (bitmap != null) { bitmap.recycle(); bitmap = null; }
    }

    private int dp(int value) { return AndroidUtilities.dp(value); }
    static ImageView closeButton(Context context, Runnable action) {
        ImageView close = new ImageView(context);
        close.setImageResource(R.drawable.msg_close);
        close.setScaleType(ImageView.ScaleType.CENTER);
        close.setColorFilter(Theme.getColor(Theme.key_dialogTextBlack), android.graphics.PorterDuff.Mode.SRC_IN);
        close.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector)));
        close.setContentDescription(LocaleController.getString(R.string.Close));
        close.setTag("rebekka_sheet_close");
        close.setOnClickListener(view -> action.run());
        return close;
    }
    private GradientDrawable shape(int color, int radius) {
        GradientDrawable result = new GradientDrawable(); result.setColor(color); result.setCornerRadius(dp(radius)); return result;
    }
    private TextView text(String value, int size, int color) {
        TextView view = new TextView(getContext()); view.setText(value); view.setTextSize(size); view.setTextColor(color); return view;
    }
    private Button button(String label, boolean filled) {
        Button view = new Button(getContext()); view.setText(label); view.setTextSize(16); view.setAllCaps(false);
        int accent = Theme.getColor(Theme.key_dialogTextBlue);
        view.setTextColor(filled ? Theme.getColor(Theme.key_featuredStickers_buttonText) : accent);
        view.setBackground(shape(filled ? accent : Theme.getColor(Theme.key_dialogBackgroundGray), 28));
        view.setMinHeight(dp(48)); return view;
    }
}
