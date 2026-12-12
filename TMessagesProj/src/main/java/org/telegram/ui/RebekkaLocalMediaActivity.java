package org.telegram.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Bitmap;
import android.net.Uri;
import android.view.View;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.ProgressBar;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.RebekkaLocalMedia;
import org.telegram.messenger.RebekkaSharedProfiles;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.R;
import org.telegram.messenger.rebekka.RebekkaBannerCrop;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RebekkaLocalMediaDrawable;
import org.telegram.ui.Components.RebekkaBannerCropView;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.concurrent.Future;

/** System document picker: no broad storage permission and no Telegram file uploads. */
public final class RebekkaLocalMediaActivity extends BaseFragment {
    private static final int PICK_MEDIA = 47128;
    private final boolean banner;
    private final long peer;
    private Future<?> task;
    private RebekkaLocalMediaDrawable drawable;
    private View preview;
    private RebekkaBannerCropView cropView;
    private LinearLayout cropControls;
    private SeekBar zoom;
    private TextView zoomLabel;
    private Bitmap cropBitmap;
    private Uri pendingUri;
    private int previewGeneration;
    private boolean previewLoading;
    private String previewError;
    private LinearLayout previewOverlay;
    private TextView previewMessage;
    private ProgressBar previewProgress;
    private ButtonWithCounterView previewCancel;
    private TextView status;
    private ButtonWithCounterView choose, remove, publish, cancelImport;
    private int importGeneration, importProgress;
    private boolean importing;
    private final long expectedOwner;
    private boolean destroyed, resumed, publishing;
    public RebekkaLocalMediaActivity(int account, long peer, boolean banner) {
        currentAccount = account; this.peer = peer; this.banner = banner;
        expectedOwner = UserConfig.getInstance(account).getClientUserId();
    }
    public static void showSettings(BaseFragment parent) { parent.presentFragment(new RebekkaLocalMediaActivity(parent.getCurrentAccount(), 0, false)); }
    public static void showBanner(BaseFragment parent) {
        int account = parent.getCurrentAccount();
        UserConfig config = UserConfig.getInstance(account);
        if (config.isClientActivated() && config.getClientUserId() > 0)
            parent.presentFragment(new RebekkaLocalMediaActivity(account, config.getClientUserId(), true));
    }
    @Override public View createView(Context context) {
        RebekkaBannerCrop savedCrop = cropView == null ? RebekkaBannerCrop.CENTER : cropView.getCrop();
        if (cropView != null) cropView.setImage(null);
        // ImageReceiver invalidations are bound to their original parent View.
        // Re-create only when the host View is actually rebuilt, not on resume.
        if (drawable != null) { drawable.release(); drawable = null; }
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle(banner ? "Фон профиля" : "Анимированные обои");
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() { @Override public void onItemClick(int id) { if (id == -1) finishFragment(); } });
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray, getResourceProvider()));
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(16), AndroidUtilities.dp(20), AndroidUtilities.dp(20));
        scroll.addView(layout);
        TextView explanation = new TextView(context);
        explanation.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        explanation.setTextSize(16);
        explanation.setText(banner ? "Фото, GIF или видео в профиле. Видно пользователям Rebekka." : "Фото, GIF или видео из галереи. Обои сохраняются только на устройстве.");
        layout.addView(explanation, LayoutHelper.createLinear(-1, -2));
        preview = new View(context) { @Override protected void onDraw(Canvas canvas) { super.onDraw(canvas); if (drawable != null) { drawable.setBounds(0, 0, getWidth(), getHeight()); drawable.draw(canvas); } } };
        preview.setTag("rebekka_media_preview");
        preview.setContentDescription(banner ? "Предпросмотр фона профиля" : "Предпросмотр обоев чата");
        preview.setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(20), Theme.getColor(Theme.key_windowBackgroundWhite, getResourceProvider())));
        preview.setClipToOutline(true);
        FrameLayout previewFrame = new FrameLayout(context) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                heightSpec = View.MeasureSpec.makeMeasureSpec(Math.round(View.MeasureSpec.getSize(widthSpec) * (banner ? 9f / 16f : 16f / 9f)), View.MeasureSpec.EXACTLY);
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        previewFrame.addView(preview, LayoutHelper.createFrame(-1, -1));
        {
            cropView = new RebekkaBannerCropView(context);
            cropView.setTag(banner ? "rebekka_banner_crop" : "rebekka_wallpaper_crop");
            cropView.setVisibility(View.GONE);
            cropView.setBackground(preview.getBackground().getConstantState().newDrawable());
            cropView.setClipToOutline(true);
            if (hasCropImage()) {
                cropView.setImage(cropBitmap);
                cropView.setCrop(savedCrop);
                cropView.setVisibility(View.VISIBLE);
            }
            previewFrame.addView(cropView, LayoutHelper.createFrame(-1, -1));
            preview.setOnClickListener(v -> {
                if (!canEdit()) return;
                File file = previewFile();
                if (file != null) prepareCrop(Uri.fromFile(file));
            });
        }
        previewOverlay = new LinearLayout(context);
        previewOverlay.setTag("rebekka_media_preview_overlay");
        previewOverlay.setOrientation(LinearLayout.VERTICAL);
        previewOverlay.setGravity(Gravity.CENTER);
        previewOverlay.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(8), AndroidUtilities.dp(12), AndroidUtilities.dp(8));
        previewOverlay.setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(20), Theme.getColor(Theme.key_windowBackgroundWhite, getResourceProvider())));
        previewProgress = new ProgressBar(context);
        previewProgress.setTag("rebekka_media_preview_progress");
        previewOverlay.addView(previewProgress, LayoutHelper.createLinear(20, 20));
        previewMessage = new TextView(context);
        previewMessage.setTag("rebekka_media_preview_message");
        previewMessage.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, getResourceProvider()));
        previewMessage.setTextSize(13);
        previewMessage.setGravity(Gravity.CENTER);
        previewMessage.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        previewOverlay.addView(previewMessage, LayoutHelper.createLinear(-1, -2, 0, 4, 0, 0));
        previewCancel = mediaButton(context, "Отмена", false);
        previewCancel.setTag("rebekka_media_preview_cancel");
        previewCancel.setOnClickListener(v -> { if (previewLoading) cancelPreview(); });
        previewOverlay.addView(previewCancel, LayoutHelper.createLinear(-1, 48, 0, 2, 0, 0));
        previewFrame.addView(previewOverlay, LayoutHelper.createFrame(-1, -1));
        layout.addView(previewFrame, LayoutHelper.createLinear(-1, -2, 0, 16, 0, 12));
        {
            cropControls = new LinearLayout(context);
            cropControls.setOrientation(LinearLayout.VERTICAL);
            cropControls.setVisibility(hasCropImage() ? View.VISIBLE : View.GONE);
            zoomLabel = new TextView(context);
            zoomLabel.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
            zoomLabel.setTextSize(14);
            cropControls.addView(zoomLabel, LayoutHelper.createLinear(-1, -2));
            zoom = new SeekBar(context);
            zoom.setMax(300);
            zoom.setContentDescription("Масштаб фона");
            zoom.setTag(banner ? "rebekka_banner_zoom" : "rebekka_wallpaper_zoom");
            zoom.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) { if (fromUser) cropView.setZoom(1 + value / 100f); }
                @Override public void onStartTrackingTouch(SeekBar bar) { }
                @Override public void onStopTrackingTouch(SeekBar bar) { }
            });
            cropControls.addView(zoom, LayoutHelper.createLinear(-1, 48));
            cropView.setOnCropChanged(() -> {
                zoom.setProgress(Math.round((cropView.getCrop().zoom - 1) * 100));
                zoomLabel.setText("Масштаб · " + Math.round(cropView.getCrop().zoom * 100) + "%");
            });
            zoom.setProgress(Math.round((cropView.getCrop().zoom - 1) * 100));
            zoomLabel.setText("Масштаб · " + Math.round(cropView.getCrop().zoom * 100) + "%");
            TextView hint = new TextView(context);
            hint.setText("Сдвиньте фон и измените масштаб двумя пальцами.");
            hint.setTextSize(13);
            hint.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
            cropControls.addView(hint, LayoutHelper.createLinear(-1, -2));
            ButtonWithCounterView reset = mediaButton(context, "Сбросить кадрирование", false);
            reset.setTag(banner ? "rebekka_banner_reset_crop" : "rebekka_wallpaper_reset_crop");
            reset.setOnClickListener(v -> { if (task == null && !publishing) cropView.resetCrop(); });
            cropControls.addView(reset, LayoutHelper.createLinear(-1, 48));
            layout.addView(cropControls, LayoutHelper.createLinear(-1, -2, 0, 0, 0, 12));
        }
        status = new TextView(context);
        status.setTag("rebekka_media_status");
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        status.setTextSize(14);
        layout.addView(status, LayoutHelper.createLinear(-1, -2));
        cancelImport = mediaButton(context, "Отменить обработку", false);
        cancelImport.setTag("rebekka_media_cancel_import");
        cancelImport.setVisibility(importing ? View.VISIBLE : View.GONE);
        cancelImport.setOnClickListener(v -> {
            if (!importing) return;
            // The worker also rejects cancellation once its commit boundary
            // starts, not just after completion. Keep that result alive rather
            // than claiming cancellation after the wallpaper was saved.
            if (task != null && !task.cancel(true)) {
                status.setText("Завершаем обработку…");
                return;
            }
            importGeneration++;
            task = null;
            importing = false;
            refresh();
            status.setText("Обработка отменена");
        });
        layout.addView(cancelImport, LayoutHelper.createLinear(-1, 48, 0, 4, 0, 0));
        choose = mediaButton(context, "Выбрать из галереи", true);
        choose.setTag("rebekka_media_choose");
        choose.setOnClickListener(v -> {
            if (!canEdit()) return;
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try { startActivityForResult(intent, PICK_MEDIA); } catch (Exception ex) { status.setText("Не удалось открыть выбор файлов"); }
        });
        layout.addView(choose, LayoutHelper.createLinear(-1, 50, 0, 16, 0, 0));
        remove = mediaButton(context, banner ? "Убрать фон профиля" : "Вернуть фон Telegram", false);
        remove.setTag("rebekka_media_remove");
        remove.setOnClickListener(v -> {
            if (!canEdit()) return;
            clearCrop();
            if (banner) {
                setBusy(true);
                RebekkaSharedProfiles.publishBanner(currentAccount, null, true, error -> {
                    if (destroyed || !sameOwner()) return;
                    setBusy(false);
                    if (error != null) { status.setText(error); return; }
                    removeLocal();
                });
            } else removeLocal();
        });
        {
            publish = mediaButton(context, banner ? "Сохранить фон" : "Применить обои", false);
            publish.setTag(banner ? "rebekka_media_publish" : "rebekka_wallpaper_apply");
            publish.setOnClickListener(v -> {
                if (!canEdit()) return;
                if (pendingUri != null) importSelected(pendingUri);
                else if (banner) publishLocal();
            });
            layout.addView(publish, LayoutHelper.createLinear(-1, 50, 0, 4, 0, 0));
        }
        layout.addView(remove, LayoutHelper.createLinear(-1, 50, 0, 4, 0, 0));
        TextView limits = new TextView(context);
        limits.setText("Фото до 2560 px · видео до Full HD · анимация до 6 секунд без звука");
        limits.setTextSize(12);
        limits.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        layout.addView(limits, LayoutHelper.createLinear(-1, -2, 0, 12, 0, 0));
        fragmentView = scroll;
        refresh();
        return fragmentView;
    }
    private ButtonWithCounterView mediaButton(Context context, String title, boolean filled) {
        ButtonWithCounterView button = new ButtonWithCounterView(context, filled, getResourceProvider());
        button.setRound();
        button.setText(title, false);
        return button;
    }
    private void refresh() {
        File file = previewFile();
        if (drawable != null && (file == null || !file.equals(drawable.file()))) { drawable.release(); drawable = null; }
        if (file != null && preview != null && drawable == null) drawable = new RebekkaLocalMediaDrawable(preview, file, currentAccount);
        if (drawable != null) {
            if (resumed && pendingUri == null) drawable.resume(); else drawable.pause();
        }
        if (preview != null) preview.invalidate();
        if (status != null && task == null && !publishing) status.setText(previewError != null ? previewError : pendingUri != null ? "Настройте положение и сохраните фон" : file == null ? "Выберите фото, GIF или видео" : (banner ? "Фон сохранён · " : "Обои установлены · ") + ((file.length() + 999) / 1000) + " КБ");
        updatePreviewOverlay();
        updateControls();
    }
    private File previewFile() {
        if (!sameOwner() || banner && peer != expectedOwner) return null;
        File file = RebekkaLocalMedia.get(currentAccount, peer, banner);
        return file != null || !banner ? file : RebekkaSharedProfiles.banner(peer);
    }
    private boolean hasCropImage() { return cropBitmap != null && !cropBitmap.isRecycled() && pendingUri != null; }
    private void updatePreviewOverlay() {
        if (previewOverlay == null) return;
        boolean image = hasCropImage() || previewFile() != null;
        previewOverlay.setVisibility(previewLoading || !image ? View.VISIBLE : View.GONE);
        previewProgress.setVisibility(previewLoading ? View.VISIBLE : View.GONE);
        previewCancel.setVisibility(previewLoading ? View.VISIBLE : View.GONE);
        previewMessage.setText(previewLoading ? "Открываем медиа…" : previewError != null ? previewError : "Выберите фото, GIF или видео");
        // A previous real frame stays underneath; this surface describes state,
        // never pretends that generated placeholder pixels are the chosen image.
        previewOverlay.getBackground().setAlpha(previewLoading && image ? 225 : 255);
    }
    private boolean sameOwner() { return expectedOwner > 0 && getUserConfig().isClientActivated() && getUserConfig().getClientUserId() == expectedOwner; }
    private boolean canEdit() {
        if (!sameOwner()) { finishFragment(); return false; }
        if (banner && peer != expectedOwner) { status.setText("Менять баннер может только владелец профиля"); return false; }
        return task == null && !publishing;
    }
    private void updateControls() {
        boolean allowed = sameOwner() && (!banner || peer == expectedOwner);
        boolean busy = publishing || task != null;
        File file = allowed ? RebekkaLocalMedia.get(currentAccount, peer, banner) : null;
        if (choose != null) { choose.setEnabled(allowed && !busy); choose.setLoading(task != null); }
        if (remove != null) remove.setEnabled(allowed && !busy && (file != null || banner && RebekkaSharedProfiles.banner(peer) != null));
        if (publish != null) { publish.setEnabled(allowed && !busy && (pendingUri != null || banner && file != null)); publish.setLoading(publishing || task != null); }
        if (cropView != null) cropView.setEnabled(allowed && !busy);
        if (zoom != null) zoom.setEnabled(allowed && !busy);
        if (cancelImport != null) cancelImport.setVisibility(importing ? View.VISIBLE : View.GONE);
    }
    private void setBusy(boolean busy) { publishing = busy; updateControls(); }
    private void removeLocal() {
        try { RebekkaLocalMedia.remove(currentAccount, peer, banner); refresh(); }
        catch (Exception ex) { status.setText("Не удалось убрать медиа"); }
    }
    private void publishLocal() {
        File file = RebekkaLocalMedia.get(currentAccount, peer, true);
        if (file == null) { status.setText("Сначала выберите фон"); return; }
        setBusy(true); status.setText("Публикуем фон…");
        RebekkaSharedProfiles.publishBanner(currentAccount, file, false, error -> {
            if (destroyed || !sameOwner()) return;
            setBusy(false); refresh();
            status.setText(error == null ? "Фон обновлён" : error);
        });
    }
    @Override public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        if (requestCode != PICK_MEDIA || resultCode != Activity.RESULT_OK || data == null || data.getData() == null || destroyed) return;
        if (!canEdit()) return;
        prepareCrop(data.getData());
    }
    private void prepareCrop(Uri uri) {
        if (previewLoading) cancelPreview();
        final int generation = ++previewGeneration;
        previewLoading = true;
        previewError = null;
        status.setText("Открываем медиа…");
        updatePreviewOverlay();
        WeakReference<RebekkaLocalMediaActivity> weak = new WeakReference<>(this);
        try {
            task = RebekkaLocalMedia.loadPreview(uri, (bitmap, error) -> {
                RebekkaLocalMediaActivity owner = weak.get();
                if (owner == null || owner.destroyed || generation != owner.previewGeneration || !owner.sameOwner()) {
                    if (bitmap != null) bitmap.recycle();
                    if (owner != null && !owner.destroyed && generation == owner.previewGeneration && !owner.sameOwner()) {
                        owner.task = null;
                        owner.clearCrop();
                        owner.finishFragment();
                    }
                    return;
                }
                owner.task = null;
                owner.previewLoading = false;
                if (error != null || bitmap == null) {
                    if (bitmap != null) bitmap.recycle();
                    owner.previewError = error == null ? "Не удалось открыть медиа" : error;
                    owner.refresh();
                    return;
                }
                // Replace only after a successful decode; failed/cancelled loads
                // must not recycle the user's last working crop or its transform.
                owner.cropView.setImage(null);
                if (owner.cropBitmap != null) owner.cropBitmap.recycle();
                owner.cropBitmap = bitmap;
                owner.pendingUri = uri;
                owner.cropView.setImage(bitmap);
                owner.cropView.setVisibility(View.VISIBLE);
                owner.cropControls.setVisibility(View.VISIBLE);
                owner.zoom.setProgress(0);
                owner.zoomLabel.setText("Масштаб · 100%");
                if (owner.drawable != null) owner.drawable.pause();
                owner.refresh();
            });
            updateControls();
        } catch (Exception ex) {
            task = null; previewLoading = false;
            previewError = "Обработка занята; попробуйте позже";
            refresh();
        }
    }
    private void cancelPreview() {
        previewGeneration++;
        if (previewLoading && task != null) task.cancel(true);
        task = null; previewLoading = false; previewError = null;
        refresh();
    }
    private void clearCrop() {
        previewGeneration++;
        previewLoading = false;
        previewError = null;
        pendingUri = null;
        if (cropView != null) { cropView.setImage(null); cropView.setVisibility(View.GONE); }
        if (cropControls != null) cropControls.setVisibility(View.GONE);
        if (cropBitmap != null) { cropBitmap.recycle(); cropBitmap = null; }
        updatePreviewOverlay();
    }
    private void importSelected(Uri uri) {
        final int generation = ++importGeneration;
        importing = true;
        importProgress = 0;
        status.setText("Сохраняем медиа…");
        WeakReference<RebekkaLocalMediaActivity> weak = new WeakReference<>(this);
        try {
            task = RebekkaLocalMedia.importMedia(currentAccount, peer, banner, uri, cropView.getCrop(), percentage -> {
                RebekkaLocalMediaActivity owner = weak.get();
                if (owner == null || owner.destroyed || !owner.sameOwner() || generation != owner.importGeneration || !owner.importing) return;
                owner.importProgress = Math.max(owner.importProgress, percentage);
                owner.status.setText("Сохраняем медиа… " + owner.importProgress + "%");
            }, (file, error) -> {
                RebekkaLocalMediaActivity owner = weak.get();
                if (owner == null || owner.destroyed || generation != owner.importGeneration) return;
                owner.task = null;
                owner.importing = false;
                if (!owner.sameOwner()) { owner.finishFragment(); return; }
                if (error == null) owner.clearCrop();
                owner.refresh();
                if (error != null) owner.status.setText(error);
                else if (owner.banner) owner.publishLocal();
            });
            updateControls();
        } catch (Exception ex) { task = null; importing = false; updateControls(); status.setText("Обработка занята; попробуйте позже"); }
    }
    @Override public void onResume() {
        super.onResume();
        if (!sameOwner()) { clearCrop(); finishFragment(); return; }
        resumed = true;
        if (preview != null) refresh();
    }
    @Override public void onPause() { resumed = false; if (drawable != null) drawable.pause(); super.onPause(); }
    @Override public void onFragmentDestroy() {
        destroyed = true;
        importGeneration++;
        if (task != null) task.cancel(true);
        clearCrop();
        if (drawable != null) { drawable.release(); drawable = null; }
        super.onFragmentDestroy();
    }
}
