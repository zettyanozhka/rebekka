package org.telegram.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.RebekkaAppearance;
import org.telegram.messenger.RebekkaMediaSettings;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Switch;

/** Working local camera, sticker-history and file-pipeline controls. */
public class RebekkaMediaSettingsActivity extends BaseFragment {
    private Context viewContext;
    private LinearLayout content;
    private org.telegram.ui.Components.RebekkaSettingsScrollView scroll;

    public static String localizedTitle() { return tr("Камера и медиа", "Camera and media"); }

    private static String tr(String ru, String en) {
        String language = LocaleController.getInstance().getCurrentLocale().getLanguage();
        return "ru".equals(language) || "uk".equals(language) || "be".equals(language) ? ru : en;
    }

    @Override
    public View createView(Context context) {
        final int restoredY = scroll == null ? 0 : scroll.getRestorableScrollY();
        viewContext = context;
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle(localizedTitle());
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) { if (id == -1) finishFragment(); }
        });
        FrameLayout frame = new FrameLayout(context);
        fragmentView = frame;
        frame.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        scroll = new org.telegram.ui.Components.RebekkaSettingsScrollView(context);
        scroll.restorePosition(restoredY);
        scroll.setFillViewport(true);
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        frame.addView(scroll, LayoutHelper.createFrame(-1, -1));
        fill();
        return frame;
    }

    private void fill() {
        int oldY = scroll.getRestorableScrollY();
        content.removeAllViews();
        int margin = RebekkaAppearance.isMaterial3() ? 16 : 0;
        content.setPadding(dp(margin), dp(12), dp(margin), dp(28));

        section(tr("Камера видеосообщений", "Video-message camera"));
        LinearLayout camera = card();
        action(camera, tr("Тип камеры", "Camera API"), SharedConfig.isUsingCamera2(currentAccount) ? "Camera 2" : "Camera 1", () ->
                showDialog(new AlertDialog.Builder(getParentActivity())
                        .setTitle(tr("Камера видеосообщений", "Video-message camera"))
                        .setItems(new CharSequence[]{"Camera 1", "Camera 2"}, (dialog, which) -> {
                            if (SharedConfig.isUsingCamera2(currentAccount) != (which == 1)) SharedConfig.toggleUseCamera2(currentAccount);
                            fill();
                        }).setNegativeButton(LocaleController.getString(R.string.Cancel), null).create()));
        action(camera, tr("Камера по умолчанию", "Default camera"), RebekkaMediaSettings.defaultFrontCamera() ? tr("Фронтальная", "Front") : tr("Основная", "Back"), () ->
                showDialog(new AlertDialog.Builder(getParentActivity())
                        .setTitle(tr("Камера по умолчанию", "Default camera"))
                        .setItems(new CharSequence[]{tr("Фронтальная", "Front"), tr("Основная", "Back")}, (dialog, which) -> {
                            RebekkaMediaSettings.setDefaultFrontCamera(which == 0); fill();
                        }).setNegativeButton(LocaleController.getString(R.string.Cancel), null).create()));
        toggle(camera, tr("Запоминать последнюю камеру", "Remember last camera"),
                tr("Для следующего видеосообщения вместо камеры по умолчанию. При отсутствии выбранной камеры используется доступная.", "Use the last camera for the next video message instead of the default. If unavailable, use an available camera."),
                RebekkaMediaSettings.rememberLastCamera(), () -> {
                    RebekkaMediaSettings.setRememberLastCamera(!RebekkaMediaSettings.rememberLastCamera()); fill();
                });
        toggle(camera, tr("Статичный зум", "Persistent pinch zoom"),
                tr("При отпускании пальцев зум не сбрасывается; следующий щипок продолжает его. Сброс при новой записи, смене камеры или возобновлении камеры.", "Releasing your fingers keeps the zoom; the next pinch continues from it. Resets for a new recording, camera switch or camera resume."),
                RebekkaMediaSettings.staticZoom(), () -> {
                    RebekkaMediaSettings.setStaticZoom(!RebekkaMediaSettings.staticZoom()); fill();
                });
        note(tr("Только круглые видеосообщения. Фото, истории и звонки используют свои камеры. После смены Camera 1/2 открой чат заново.", "Round video messages only. Photos, stories and calls have separate camera pipelines. Reopen the chat after changing Camera 1/2."));

        section(tr("Передача файлов", "File transfers"));
        LinearLayout transfer = card();
        String[] modes = {tr("Откл. · штатно", "Off · default"), tr("Быстро · до 8 частей", "Fast · up to 8 parts"), tr("Ультра · до 16 частей", "Ultra · up to 16 parts")};
        action(transfer, tr("Параллельность скачивания", "Download parallelism"), modes[RebekkaMediaSettings.downloadMode()], () ->
                showDialog(new AlertDialog.Builder(getParentActivity())
                        .setTitle(tr("Параллельность скачивания", "Download parallelism"))
                        .setItems(modes, (dialog, which) -> {
                            if (which == RebekkaMediaSettings.DOWNLOAD_ULTRA) {
                                showDialog(new AlertDialog.Builder(getParentActivity())
                                        .setTitle(tr("Ультра", "Ultra"))
                                        .setMessage(tr("До 16 одновременных частей файла. Может ухудшить потоковое видео и стабильность на слабой сети. Серверная скорость и Premium не меняются.", "Up to 16 simultaneous file parts. May worsen streaming and stability on a weak connection. Does not change server bandwidth or Premium."))
                                        .setPositiveButton(tr("Включить", "Enable"), (confirmation, button) -> { RebekkaMediaSettings.setDownloadMode(which); fill(); })
                                        .setNegativeButton(LocaleController.getString(R.string.Cancel), null).create());
                            } else { RebekkaMediaSettings.setDownloadMode(which); fill(); }
                        }).setNegativeButton(LocaleController.getString(R.string.Cancel), null).create()));
        toggle(transfer, tr("Параллельность отправки ×2", "Upload parallelism ×2"),
                tr("Удваивает число частей в полёте, максимум 32. Размер частей и лимиты Telegram не меняются.", "Doubles in-flight parts, at most 32. Does not change part sizes or Telegram limits."),
                RebekkaMediaSettings.uploadAcceleration(), () -> {
                    RebekkaMediaSettings.setUploadAcceleration(!RebekkaMediaSettings.uploadAcceleration()); fill();
                });
        note(tr("Применяется к новым операциям. На соединениях, которые Telegram считает медленными, и при LIMIT_INVALID сохраняется безопасный режим. Ускорение не гарантируется: влияют сеть и сервер. Больше параллельных частей означает больше памяти, трафика в полёте и расхода батареи.", "Applies to new operations. Connections Telegram classifies as slow and LIMIT_INVALID keep safe defaults. Speed is not guaranteed: network and server still matter. More in-flight parts use more memory and battery."));

        section(tr("Недавние стикеры", "Recent stickers"));
        LinearLayout stickers = card();
        toggle(stickers, tr("Расширенная локальная история", "Extended local history"),
                tr("До 1000 недавних обычных стикеров на аккаунт вместо короткого списка. Избранное, GIF и серверные лимиты не меняются.", "Keep up to 1000 recent regular stickers per account instead of the short list. Favorites, GIFs and server limits are unchanged."),
                RebekkaMediaSettings.extendedRecentStickers(), () -> {
                    RebekkaMediaSettings.setExtendedRecentStickers(!RebekkaMediaSettings.extendedRecentStickers()); fill();
                });
        note(tr("История начинает накапливаться после включения; отсутствующие ранее стикеры не восстанавливаются. Для обновления открытой панели закрой и открой её. После выключения короткий список восстановится при следующем обновлении/добавлении; старая локальная история может быть вытеснена.", "History accumulates after enabling; older missing stickers cannot be recovered. Close and reopen an open sticker panel to refresh it. Turning this off restores the short list on the next update/addition and may evict the local tail."));

        section(tr("Недоступно в этой сборке", "Not available in this build"));
        LinearLayout capabilities = card();
        info(capabilities, "CameraX", tr("Не встроен. Доступны настоящие Camera 1 и Camera 2; это не переименованный CameraX.", "Not bundled. Genuine Camera 1 and Camera 2 are available; neither is relabeled CameraX."));
        info(capabilities, tr("Офлайн-распознавание Vosk", "Offline Vosk transcription"), tr("Библиотека и языковые модели не встроены. Выбора языка и фиктивного переключателя нет. Штатная облачная расшифровка сохраняет права Telegram.", "The library and language models are not bundled. No nonfunctional language picker or switch. Built-in cloud transcription keeps Telegram's entitlement checks."));
        scroll.restorePosition(oldY);
    }

    private void section(String title) {
        TextView label = text(title, 13, Theme.key_windowBackgroundWhiteBlueHeader, true);
        content.addView(label, LayoutHelper.createLinear(-1, -2, 16, 14, 16, 8));
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(viewContext);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable background = new GradientDrawable();
        background.setColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        background.setCornerRadius(dp(RebekkaAppearance.isMaterial3() ? 20 : 0));
        card.setBackground(background);
        content.addView(card, LayoutHelper.createLinear(-1, -2));
        return card;
    }

    private LinearLayout row(LinearLayout parent, String title, String detail) {
        LinearLayout row = new LinearLayout(viewContext);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(13), dp(16), dp(13));
        LinearLayout copy = new LinearLayout(viewContext);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.addView(text(title, 15, Theme.key_windowBackgroundWhiteBlackText, false), LayoutHelper.createLinear(-1, -2));
        if (detail != null) copy.addView(text(detail, 12, Theme.key_windowBackgroundWhiteGrayText, false), LayoutHelper.createLinear(-1, -2, 0, 5, 0, 0));
        row.addView(copy, LayoutHelper.createLinear(0, -2, 1f));
        parent.addView(row, LayoutHelper.createLinear(-1, -2));
        return row;
    }

    private void action(LinearLayout parent, String title, String detail, Runnable action) {
        LinearLayout row = row(parent, title, detail);
        row.addView(text("›", 22, Theme.key_windowBackgroundWhiteBlueText, false), LayoutHelper.createLinear(-2, -2, 12, 0, 0, 0));
        row.setBackground(Theme.getSelectorDrawable(false));
        row.setOnClickListener(v -> { if (getParentActivity() != null) action.run(); });
    }

    private void toggle(LinearLayout parent, String title, String detail, boolean checked, Runnable action) {
        LinearLayout row = row(parent, title, detail);
        Switch toggle = new Switch(viewContext);
        toggle.setColors(Theme.key_switchTrack, Theme.key_switchTrackChecked, Theme.key_windowBackgroundWhite, Theme.key_windowBackgroundWhite);
        toggle.setChecked(checked, false);
        toggle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(toggle, LayoutHelper.createLinear(42, 32, 12, 0, 0, 0));
        row.setBackground(Theme.getSelectorDrawable(false));
        row.setOnClickListener(v -> action.run());
        row.setContentDescription(title + ". " + detail);
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Switch"); info.setCheckable(true); info.setChecked(checked);
            }
        });
    }

    private void info(LinearLayout parent, String title, String detail) { row(parent, title, detail); }

    private void note(String value) {
        content.addView(text(value, 12, Theme.key_windowBackgroundWhiteGrayText, false), LayoutHelper.createLinear(-1, -2, 16, 8, 16, 4));
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView text = new TextView(viewContext);
        text.setText(value);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        text.setTextColor(Theme.getColor(color));
        text.setTypeface(RebekkaAppearance.getTypefaceForStyle(bold ? Typeface.BOLD : Typeface.NORMAL));
        text.setGravity(Gravity.START);
        return text;
    }

    private static int dp(float value) { return AndroidUtilities.dp(value); }
}
