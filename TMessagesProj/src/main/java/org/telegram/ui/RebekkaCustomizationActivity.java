package org.telegram.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.RebekkaAppearance;
import org.telegram.messenger.RebekkaCustomization;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Switch;

/** Native settings with actual rendering consumers; no placeholder switches. */
public final class RebekkaCustomizationActivity extends BaseFragment {
    private LinearLayout content;
    private org.telegram.ui.Components.RebekkaSettingsScrollView scroll;
    private Context viewContext;
    private final String focusTitle;
    private View focusRow;
    private boolean focusApplied;

    public RebekkaCustomizationActivity() {
        this(null);
    }

    /** Used by local settings search; it never changes the selected preference. */
    public RebekkaCustomizationActivity(String focusTitle) {
        this.focusTitle = focusTitle;
    }

    private static String tr(String ru, String en) {
        String language = LocaleController.getInstance().getCurrentLocale().getLanguage();
        return "ru".equals(language) || "uk".equals(language) || "be".equals(language) ? ru : en;
    }

    @Override
    public View createView(Context context) {
        final int restoredY = scroll == null ? 0 : scroll.getRestorableScrollY();
        viewContext = context;
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle(tr("Оформление", "Appearance"));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) { if (id == -1) finishFragment(); }
        });
        FrameLayout frame = new FrameLayout(context);
        frame.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        fragmentView = frame;
        scroll = new org.telegram.ui.Components.RebekkaSettingsScrollView(context);
        scroll.restorePosition(restoredY);
        scroll.setFillViewport(true);
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(20), dp(16), dp(32));
        focusRow = null;
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        frame.addView(scroll, LayoutHelper.createFrame(-1, -1));

        header(tr("Аватарки", "Avatars"));
        LinearLayout avatars = card();
        AvatarPreview preview = new AvatarPreview(context);
        avatars.addView(preview, LayoutHelper.createLinear(-1, 100));
        TextView scope = text(tr("Список чатов, поиск и заголовки чатов. Особые значки сообществ и монофорумов сохраняют штатную форму.", "Chat list, search and chat headers. Special community and monoforum icons keep their native shape."), 12, false);
        scope.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        avatars.addView(scope, LayoutHelper.createLinear(-1, -2, 16, 0, 16, 8));
        TextView label = text(roundingLabel(RebekkaCustomization.getAvatarRounding()), 15, false);
        avatars.addView(label, LayoutHelper.createLinear(-1, -2, 16, 6, 16, 4));
        SeekBar rounding = new SeekBar(context);
        rounding.setMax(100);
        rounding.setProgress(RebekkaCustomization.getAvatarRounding());
        rounding.setContentDescription(tr("Закругление аватарок: квадрат — круг", "Avatar rounding: square to circle"));
        avatars.addView(rounding, LayoutHelper.createLinear(-1, 48, 12, 0, 12, 4));
        rounding.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                label.setText(roundingLabel(value));
                preview.percent = value;
                preview.invalidate();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                RebekkaCustomization.setAvatarRounding(bar.getProgress());
                refreshRendering();
            }
        });
        toggle(avatars, tr("Единое закругление", "Same rounding for forums"),
                tr("Форумы используют выбранную форму вместо своей стандартной.", "Forums use the chosen shape instead of their native shape."),
                RebekkaCustomization.unifiedForums(), () -> RebekkaCustomization.setUnifiedForums(!RebekkaCustomization.unifiedForums()));
        toggle(avatars, tr("Аватарка в островке", "Avatar camera animation"),
                tr("При прокрутке профиля аватарка уходит в область камеры. Выключено — плавно скрывается на месте.", "Moves the profile avatar into the camera area while scrolling. When off, it fades out in place."),
                RebekkaCustomization.avatarCameraAnimation(), () -> RebekkaCustomization.setAvatarCameraAnimation(!RebekkaCustomization.avatarCameraAnimation()));

        header(tr("Список чатов", "Chat list"));
        LinearLayout chats = card();
        LinearLayout title = row(chats, tr("Текст в заголовке", "Title text"),
                RebekkaCustomization.getTitleMode() == RebekkaCustomization.TITLE_ACCOUNT ? tr("Имя аккаунта", "Account name") : "Rebekka");
        title.setOnClickListener(v -> showDialog(new AlertDialog.Builder(getParentActivity())
                .setTitle(tr("Текст в заголовке", "Title text"))
                .setItems(new CharSequence[]{"Rebekka", tr("Имя аккаунта", "Account name")}, (dialog, which) -> {
                    RebekkaCustomization.setTitleMode(which); refreshRendering();
                }).create()));
        toggle(chats, tr("Скрыть статус в заголовке", "Hide title status"),
                tr("Не показывает эмодзи-статус, звезду Premium и местный индикатор Призрака рядом с названием списка чатов.", "Hides the emoji status, Premium star and local Ghost indicator beside the chat-list title."),
                RebekkaCustomization.hideTitleStatus(), () -> RebekkaCustomization.setHideTitleStatus(!RebekkaCustomization.hideTitleStatus()));
        toggle(chats, tr("Статус Призрака в списке чатов", "Ghost status in the chat list"),
                tr("Местный значок рядом с заголовком, только пока Призрак включён. Видишь только ты; серверный статус и Premium не меняются. «Скрыть статус» имеет приоритет.", "A local icon beside the title while Ghost is on. Only you see it; server status and Premium are unchanged. Hide title status takes priority."),
                RebekkaCustomization.displayGhostStatus(), () -> RebekkaCustomization.setDisplayGhostStatus(!RebekkaCustomization.displayGhostStatus()));
        toggle(chats, tr("Заголовок списка по центру", "Center chat-list title"),
                tr("Выравнивание верхнего заголовка списка чатов.", "Aligns the main chat-list title in its available space."),
                RebekkaCustomization.centerTitles(), () -> RebekkaCustomization.setCenterTitles(!RebekkaCustomization.centerTitles()));
        toggle(chats, tr("Снег в верхней панели", "Snow in the top bar"),
                tr("Штатный эффект Telegram только в панели списка чатов. Учитывает энергосбережение и отключение анимаций.", "Native Telegram particles in the chat-list bar only. Respects power-saving and disabled animations."),
                RebekkaCustomization.snow(), () -> RebekkaCustomization.setSnow(!RebekkaCustomization.snow()));

        header(tr("Папки с чатами", "Chat folders"));
        LinearLayout folders = card();
        String[] folderModes = {tr("Только названия", "Names only"), tr("Только иконки", "Icons only"), tr("Иконки и названия", "Icons and names")};
        LinearLayout folderTitle = row(folders, tr("Заголовки папок", "Folder titles"), folderModes[RebekkaCustomization.getFolderTitleMode()]);
        folderTitle.setOnClickListener(v -> showDialog(new AlertDialog.Builder(getParentActivity())
                .setTitle(tr("Заголовки папок", "Folder titles"))
                .setItems(folderModes, (dialog, which) -> {
                    RebekkaCustomization.setFolderTitleMode(which); refreshRendering();
                }).create()));
        row(folders, tr("Иконки из аккаунта", "Account folder icons"),
                tr("Используется эмодзи папки, полученный от Telegram. Если он не задан, остаётся название. Эта настройка ничего не отправляет на сервер.", "Uses the folder emoji received from Telegram. A folder without an emoji keeps its name. This setting sends nothing to the server."));
        toggle(folders, tr("Счётчики уведомлений", "Notification badges"),
                tr("Числа непрочитанных у вкладок папок. Не меняет уведомления и прочитанность.", "Unread counts on folder tabs. Does not change notifications or read receipts."),
                RebekkaCustomization.folderBadges(), () -> RebekkaCustomization.setFolderBadges(!RebekkaCustomization.folderBadges()));
        toggle(folders, tr("Скрыть «Все чаты»", "Hide All Chats"),
                tr("Только если остаётся другая доступная папка. Порядок меняется в штатном редакторе папок; настройку можно отключить здесь.", "Only while another unlocked folder remains. Reorder in the native folder editor; restore All Chats here at any time."),
                RebekkaCustomization.hideAllChats(), () -> RebekkaCustomization.setHideAllChats(!RebekkaCustomization.hideAllChats()));
        row(folders, tr("Редактор папок", "Folder editor"), tr("Состав и порядок папок Telegram", "Telegram folder contents and order"))
                .setOnClickListener(v -> presentFragment(new FiltersSetupActivity()));

        header(tr("Боковое меню", "Side menu"));
        LinearLayout drawer = card();
        toggle(drawer, tr("Снег в боковом меню", "Snow in the side menu"),
                tr("Штатный эффект, пока меню открыто. Учитывает энергосбережение и отключение анимаций.", "Native particles while the menu is open. Respects power-saving and disabled animations."),
                RebekkaCustomization.drawerSnow(), () -> RebekkaCustomization.setDrawerSnow(!RebekkaCustomization.drawerSnow()));
        String[] menuNames = {
                tr("Мой профиль", "My profile"), tr("Сменить статус", "Change status"), tr("Архив чатов", "Archived chats"),
                tr("Создать группу", "New group"), tr("Создать секретный чат", "New secret chat"), tr("Создать канал", "New channel"),
                tr("Контакты", "Contacts"), tr("Звонки", "Calls"), tr("Избранное", "Saved Messages"), tr("Настройки Telegram", "Telegram settings"),
                tr("Браузер: закладки", "Browser: bookmarks"), tr("Сканировать QR-код", "Scan QR code"),
                tr("Режим призрака", "Ghost mode"), tr("Закрыть приложение", "Close app")};
        for (int item = 0; item < menuNames.length; item++) {
            if (item == RebekkaCustomization.MENU_GHOST) continue; // Retain its legacy mask bit, not an unused switch.
            final int menuItem = item;
            String description = item == RebekkaCustomization.MENU_EXIT
                    ? tr("С подтверждением. Закрывает окно, но не выходит из аккаунта и не отключает фоновые уведомления.", "Asks for confirmation. Closes the task, not the account; background notifications remain enabled.")
                    : tr("Показывать пункт в боковом меню", "Show this item in the side menu");
            toggle(drawer, menuNames[item], description, RebekkaCustomization.menuItemVisible(item),
                    () -> RebekkaCustomization.setMenuItemVisible(menuItem, !RebekkaCustomization.menuItemVisible(menuItem)));
        }
        row(drawer, "Rebekka", tr("Настройки Rebekka всегда доступны. Плагины не добавлены: совместимого API в этой базе нет.", "Rebekka settings stay reachable. Plugins are not added: this base has no compatible plugin API."));
        if (!focusApplied && focusRow != null) {
            final View target = focusRow;
            final org.telegram.ui.Components.RebekkaSettingsScrollView targetScroll = scroll;
            targetScroll.post(() -> {
                if (scroll != targetScroll || !target.isAttachedToWindow()) return;
                Rect bounds = new Rect();
                target.getDrawingRect(bounds);
                targetScroll.offsetDescendantRectToMyCoords(target, bounds);
                targetScroll.smoothScrollTo(0, Math.max(0, bounds.top - dp(16)));
                target.setFocusableInTouchMode(true);
                target.requestFocus();
                focusApplied = true;
            });
        }
        return fragmentView;
    }

    private String roundingLabel(int percent) {
        return tr("Закругление аватарок: ", "Avatar rounding: ") + percent + "% · " + tr("Квадрат → Круг", "Square → Circle");
    }

    private void refreshRendering() {
        AndroidUtilities.runOnUIThread(() -> {
            if (getParentLayout() != null) getParentLayout().rebuildAllFragmentViews(true, true);
        });
    }

    private void header(String title) {
        TextView header = text(title, 14, true);
        header.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader));
        content.addView(header, LayoutHelper.createLinear(-1, -2, 8, 16, 8, 10));
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(viewContext);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable background = new GradientDrawable();
        background.setColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        background.setCornerRadius(dp(RebekkaAppearance.isMaterial3() ? 22 : 12));
        card.setBackground(background);
        content.addView(card, LayoutHelper.createLinear(-1, -2));
        return card;
    }

    private LinearLayout row(LinearLayout parent, String title, String subtitle) {
        LinearLayout row = new LinearLayout(viewContext);
        row.setPadding(dp(16), dp(14), dp(16), dp(14));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(16), 0, Theme.getColor(Theme.key_listSelector)));
        LinearLayout copy = new LinearLayout(viewContext);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.addView(text(title, 16, false));
        TextView description = text(subtitle, 12, false);
        description.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        copy.addView(description, LayoutHelper.createLinear(-1, -2, 0, 5, 0, 0));
        row.addView(copy, LayoutHelper.createLinear(0, -2, 1f));
        parent.addView(row, LayoutHelper.createLinear(-1, -2));
        if (focusTitle != null && focusTitle.equals(title)) focusRow = row;
        return row;
    }

    private void toggle(LinearLayout parent, String title, String subtitle, boolean checked, Runnable action) {
        LinearLayout row = row(parent, title, subtitle);
        Switch control = new Switch(viewContext);
        control.setColors(Theme.key_switchTrack, Theme.key_switchTrackChecked, Theme.key_windowBackgroundWhite, Theme.key_windowBackgroundWhite);
        control.setChecked(checked, false);
        control.setFocusable(false);
        control.setClickable(false);
        control.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(control, LayoutHelper.createLinear(37, 28, 14, 0, 0, 0));
        row.setContentDescription(title + ". " + subtitle);
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Switch");
                info.setCheckable(true);
                info.setChecked(checked);
            }
        });
        row.setOnClickListener(view -> { action.run(); refreshRendering(); });
    }

    private TextView text(String value, int size, boolean bold) {
        TextView text = new TextView(viewContext);
        text.setText(value);
        text.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
        text.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        text.setTypeface(RebekkaAppearance.getTypefaceForStyle(bold ? Typeface.BOLD : Typeface.NORMAL));
        return text;
    }

    private static int dp(float value) { return AndroidUtilities.dp(value); }

    private static final class AvatarPreview extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private int percent = RebekkaCustomization.getAvatarRounding();
        AvatarPreview(Context context) { super(context); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        @Override protected void onDraw(Canvas canvas) {
            float side = dp(60), gap = dp(22), start = (getWidth() - side * 3 - gap * 2) / 2f;
            int[] colors = {0xff6750a4, 0xff006780, 0xff9b4056};
            for (int i = 0; i < 3; i++) {
                float x = start + (side + gap) * i, y = (getHeight() - side) / 2;
                rect.set(x, y, x + side, y + side);
                paint.setColor(colors[i]);
                float radius = side / 2 * percent / 100f;
                canvas.drawRoundRect(rect, radius, radius, paint);
                paint.setColor(0xffffffff);
                paint.setTypeface(AndroidUtilities.bold());
                paint.setTextSize(dp(26));
                paint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(new String[]{"A", "R", "M"}[i], rect.centerX(), rect.centerY() - (paint.ascent() + paint.descent()) / 2, paint);
            }
        }
    }
}
