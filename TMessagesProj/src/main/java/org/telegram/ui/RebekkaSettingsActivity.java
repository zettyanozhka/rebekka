package org.telegram.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.RebekkaAppearance;
import org.telegram.messenger.RebekkaIcons;
import org.telegram.messenger.RebekkaFeatures;
import org.telegram.messenger.RebekkaPrivacy;
import org.telegram.messenger.RebekkaHistory;
import org.telegram.messenger.RebekkaDeletedMessages;
import org.telegram.messenger.RebekkaDeletedStyle;
import org.telegram.messenger.RebekkaChannelRestrictions;
import org.telegram.messenger.RebekkaUiMode;
import org.telegram.messenger.RebekkaServices;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.TranslateController;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RebekkaCallDiagnosticsDialog;
import org.telegram.ui.Components.RebekkaSettingsSearchIndex;
import org.telegram.ui.Components.Switch;

import java.util.Locale;

/** Native Rebekka appearance, feature and connection preferences. */
public class RebekkaSettingsActivity extends BaseFragment {
    private static final int REQUEST_FONT = 7421;
    private static final int REQUEST_HISTORY_EXPORT = 7422;
    private static final int[] PALETTES = {
            0xff6750a4, 0xff006780, 0xff376b50, 0xff9b4056, 0xff827000, 0xff56596a
    };
    private org.telegram.ui.Components.RebekkaSettingsScrollView scrollView;
    private LinearLayout content;
    private Context viewContext;
    private boolean changingDesign;
    private boolean importingFont;
    private boolean exportingHistory;
    private int historyExportAccount = -1;
    private long historyExportOwner;
    private final String featurePage;
    private String pendingSearchFocus;
    private ActionBarMenuItem searchItem;
    private org.telegram.ui.Components.RebekkaSettingsScrollView searchScrollView;
    private LinearLayout searchContent;
    private String searchQuery = "";
    private boolean searchExpanded;

    public RebekkaSettingsActivity() { this(null); }

    public RebekkaSettingsActivity(String page) { featurePage = page; }

    private RebekkaSettingsActivity(String page, String focusTitle) {
        featurePage = page;
        pendingSearchFocus = focusTitle;
    }

    public static String localizedTitle() {
        return tr("Настройки Rebekka", "Rebekka settings");
    }

    private static String tr(String ru, String en) {
        String language = LocaleController.getInstance().getCurrentLocale().getLanguage();
        return "ru".equals(language) || "uk".equals(language) || "be".equals(language) ? ru : en;
    }

    @Override
    public View createView(Context context) {
        final int restoredY = scrollView == null ? 0 : scrollView.getRestorableScrollY();
        viewContext = context;
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle(pageTitle());
        actionBar.setAllowOverlayTitle(true);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1 && !changingDesign) finishFragment();
            }
        });
        searchItem = actionBar.createMenu().addItem(0, R.drawable.outline_header_search)
                .setIsSearchField(true)
                .setActionBarMenuItemSearchListener(new ActionBarMenuItem.ActionBarMenuItemSearchListener() {
                    @Override public void onSearchExpand() {
                        searchExpanded = true;
                        showSearchResults();
                    }

                    @Override public void onSearchCollapse() {
                        searchExpanded = false;
                        searchQuery = "";
                        if (searchScrollView != null) searchScrollView.setVisibility(View.GONE);
                        if (scrollView != null) scrollView.setVisibility(View.VISIBLE);
                    }

                    @Override public void onTextChanged(EditText field) {
                        searchQuery = field.getText().toString();
                        if (searchExpanded) showSearchResults();
                    }
                });
        searchItem.setSearchFieldHint(tr("Поиск настроек Rebekka", "Search Rebekka settings"));
        searchItem.getSearchField().setTypeface(RebekkaAppearance.getTypefaceForStyle(Typeface.NORMAL));
        searchItem.getSearchField().setFilters(new InputFilter[]{new InputFilter.LengthFilter(200)});
        FrameLayout frame = new FrameLayout(context);
        fragmentView = frame;
        scrollView = new org.telegram.ui.Components.RebekkaSettingsScrollView(context);
        scrollView.restorePosition(restoredY);
        scrollView.setFillViewport(true);
        scrollView.setClipToPadding(false);
        scrollView.setVerticalScrollBarEnabled(false);
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(content, new ScrollView.LayoutParams(-1, -2));
        frame.addView(scrollView, LayoutHelper.createFrame(-1, -1));
        searchScrollView = new org.telegram.ui.Components.RebekkaSettingsScrollView(context);
        searchScrollView.setFillViewport(true);
        searchScrollView.setClipToPadding(false);
        searchScrollView.setVerticalScrollBarEnabled(false);
        searchScrollView.setVisibility(View.GONE);
        searchContent = new LinearLayout(context);
        searchContent.setOrientation(LinearLayout.VERTICAL);
        searchScrollView.addView(searchContent, new ScrollView.LayoutParams(-1, -2));
        frame.addView(searchScrollView, LayoutHelper.createFrame(-1, -1));
        fillContent();
        if (searchExpanded) {
            actionBar.openSearchField(searchQuery, false);
            showSearchResults();
        }
        return fragmentView;
    }

    private void fillContent() {
        final int oldY = scrollView.getRestorableScrollY();
        final boolean md3 = RebekkaAppearance.isMaterial3();
        fragmentView.setBackgroundColor(color(Theme.key_windowBackgroundGray));
        content.removeAllViews();
        content.setPadding(dp(md3 ? 16 : 0), dp(16), dp(md3 ? 16 : 0), dp(28));

        if (featurePage != null) {
            fillFeaturePage();
            scrollView.restorePosition(oldY);
            focusSearchResult();
            return;
        }

        LinearLayout banner = new LinearLayout(viewContext);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark = new ImageView(viewContext);
        mark.setImageDrawable(RebekkaIcons.getDrawable(viewContext));
        mark.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mark.setContentDescription("Rebekka · " + RebekkaIcons.getSelectedName());
        banner.addView(mark, LayoutHelper.createLinear(62, 62, 0, 0, 14, 0));
        LinearLayout bannerCopy = new LinearLayout(viewContext);
        bannerCopy.setOrientation(LinearLayout.VERTICAL);
        bannerCopy.addView(text("Rebekka", 22, color(Theme.key_windowBackgroundWhiteBlackText), true));
        banner.addView(bannerCopy, LayoutHelper.createLinear(0, -2, 1f));
        content.addView(banner, LayoutHelper.createLinear(-1, -2, md3 ? 3 : 20, 0, md3 ? 3 : 20, 20));

        LinearLayout features = card();
        addRow(features, tr("Иконка приложения", "App icon"), RebekkaIcons.getSelectedName() + " · 20 " + tr("вариантов", "styles"), () -> openPage("icons"));
        divider(features);
        addSwitch(features, tr("Режим призрака", "Ghost mode"),
                tr("Управление исходящими уведомлениями о действиях", "Control outgoing activity notifications"),
                RebekkaPrivacy.isGhostEnabled(), this::toggleGhostMode);
        divider(features);
        addSwitch(features, tr("Локальный Premium", "Local Premium"),
                tr("Статус эмодзи, цвет имени и узор сообщений", "Emoji status, name color and message pattern"),
                RebekkaFeatures.localPremium(), () -> {
                    RebekkaFeatures.set("localPremium", !RebekkaFeatures.localPremium());
                    fillContent();
                });
        divider(features);
        addRow(features, tr("Настройки Призрака", "Ghost settings"),
                tr("Прочтение, онлайн и набор текста", "Read receipts, online status and typing"), () -> openPage("ghost"));
        divider(features);
        final int premiumAccount = currentAccount;
        final long premiumOwner = UserConfig.getInstance(premiumAccount).getClientUserId();
        addRow(features, tr("Настройки локального Premium", "Local Premium settings"),
                tr("Локальное оформление Rebekka", "Local Rebekka appearance"), () -> {
                    UserConfig account = UserConfig.getInstance(premiumAccount);
                    Activity activity = getParentActivity();
                    if (activity == null || activity.isFinishing() || activity.isDestroyed() || isFinishing() || isFinished
                            || UserConfig.selectedAccount != premiumAccount
                            || premiumOwner <= 0 || !account.isClientActivated() || account.getClientUserId() != premiumOwner) return;
                    org.telegram.messenger.RebekkaLocalPremium.showSettings(this);
                });
        divider(features);
        addRow(features, tr("Шпион", "Spy"), tr("Удалённые сообщения прямо в переписке · срок хранения и значки", "Deleted messages in the chat · retention and markers"), () -> openPage("spy"));
        divider(features);
        addRow(features, tr("Основные", "General"), tr("Перевод, время, счётчики и карты", "Translation, time, counters and maps"), () -> openPage("general"));
        divider(features);
        addRow(features, tr("Чаты и локальные функции", "Chats and local features"), tr("Стикеры, реакции и камера", "Stickers, reactions and camera"), () -> openPage("chats"));

        section(tr("Звонки", "Calls"));
        LinearLayout calls = card();
        addSwitch(calls, tr("Обход для звонков", "Call bypass"),
                tr("Использовать встроенный обход при звонках", "Use the built-in bypass for calls"),
                RebekkaServices.isCallBypassEnabled(), () -> {
                    RebekkaServices.setCallBypassEnabled(!RebekkaServices.isCallBypassEnabled());
                    fillContent();
                });
        if (org.telegram.messenger.RebekkaCallDiagnostics.isAvailable(currentAccount)) {
            divider(calls);
            addRow(calls, tr("Диагностика звонков", "Call diagnostics"),
                    tr("Отчёт о последнем звонке", "Last-call report"), () -> {
                        if (getParentActivity() != null && org.telegram.messenger.RebekkaCallDiagnostics.isAvailable(currentAccount)) {
                            AlertDialog dialog = RebekkaCallDiagnosticsDialog.create(getParentActivity(), currentAccount);
                            if (dialog != null) showDialog(dialog);
                        }
                    });
        }

        section(tr("Навигация Telegram", "Telegram navigation"));
        LinearLayout navigation = card();
        addRow(navigation, "Old UI / New UI", RebekkaUiMode.isOldUi() ? tr("Old UI · боковое меню и классическая верхняя панель", "Old UI · sidebar and classic toolbar") : tr("New UI · нижние вкладки Telegram", "New UI · Telegram bottom tabs"), this::chooseUiMode);
        note(tr("Old/New UI меняет навигацию. MD3/Telegram Design ниже меняет оформление независимо от навигации. Сообщения и аккаунты общие.", "Old/New UI changes navigation. MD3/Telegram Design below changes styling independently. Messages and accounts are shared."));

        LinearLayout design = card();
        ((LinearLayout.LayoutParams) design.getLayoutParams()).topMargin = dp(12);
        design.setBackground(shape(color(Theme.key_chat_outBubble), md3 ? 24 : 5));
        LinearLayout switchDesignRow = row(md3 ? tr("Переключиться на Telegram Design", "Switch to Telegram Design")
                        : tr("Переключиться на MD3", "Switch to MD3"),
                md3 ? tr("Обычный вид Telegram", "The familiar Telegram appearance")
                        : tr("Material 3 · твои цвета и формы", "Material 3 · your colors and shapes"), "↗", null);
        switchDesignRow.setTag(RebekkaSettingsSearchIndex.DESIGN_FOCUS);
        switchDesignRow.setMinimumHeight(dp(92));
        switchDesignRow.setOnClickListener(this::switchDesign);
        design.addView(switchDesignRow);

        section(tr("Внешний вид", "Appearance"));
        LinearLayout appearance = card();
        addRow(appearance, tr("Дополнительное оформление", "More appearance options"), tr("Аватары, заголовок, истории и эффекты", "Avatars, title, stories and effects"), () -> presentFragment(new RebekkaCustomizationActivity()));
        divider(appearance);
        addRow(appearance, tr("Тема приложения", "App theme"), themeName(), this::chooseTheme);
        divider(appearance);
        addRow(appearance, tr("Шрифт", "Font"), fontName(), this::chooseFont);
        divider(appearance);
        addRow(appearance, tr("Загрузить свой шрифт", "Import your font"),
                importingFont ? tr("Проверяем файл…", "Checking the file…") : tr(".TTF или .OTF · до 5 МБ", ".TTF or .OTF · up to 5 MB"), this::importFont);
        divider(appearance);
        addRow(appearance, tr("Размер текста", "Text size"), Math.round(RebekkaAppearance.getTextScale() * 100) + "%", this::chooseTextScale);
        divider(appearance);
        addRow(appearance, tr("Обои и параметры чатов", "Wallpaper and chat settings"),
                tr("Настоящий выбор фона Telegram", "Telegram's wallpaper picker"), () -> presentFragment(new ThemeActivity(ThemeActivity.THEME_TYPE_BASIC)));

        section(tr("Цветовая гамма", "Color palette"));
        LinearLayout palette = card();
        String[] names = {tr("Ирис", "Iris"), tr("Океан", "Ocean"), tr("Шалфей", "Sage"), tr("Роза", "Rose"), tr("Цитрус", "Citrus"), tr("Графит", "Graphite")};
        for (int line = 0; line < 2; line++) {
            LinearLayout paletteRow = new LinearLayout(viewContext);
            for (int col = 0; col < 3; col++) {
                final int index = line * 3 + col;
                LinearLayout choice = new LinearLayout(viewContext);
                choice.setOrientation(LinearLayout.VERTICAL);
                choice.setGravity(Gravity.CENTER);
                choice.setPadding(dp(4), dp(12), dp(4), dp(12));
                final boolean checked = RebekkaAppearance.getSeedColor() == PALETTES[index];
                choice.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(md3 ? 18 : 2),
                        checked ? color(Theme.key_chat_outBubble) : Color.TRANSPARENT, color(Theme.key_listSelector)));
                TextView sample = text(checked ? "✓" : "", 20, Color.WHITE, true);
                sample.setGravity(Gravity.CENTER);
                sample.setBackground(shape(PALETTES[index], 22));
                choice.addView(sample, LayoutHelper.createLinear(46, 42));
                choice.addView(text(names[index], 11, color(Theme.key_windowBackgroundWhiteBlackText), false), LayoutHelper.createLinear(-2, -2, 0, 8, 0, 0));
                choice.setContentDescription(names[index] + (checked ? tr(", выбрано", ", selected") : ""));
                choice.setOnClickListener(v -> {
                    RebekkaAppearance.setSeedColor(PALETTES[index]);
                    refreshAppearance();
                });
                paletteRow.addView(choice, LayoutHelper.createLinear(0, -2, 1f));
            }
            palette.addView(paletteRow, LayoutHelper.createLinear(-1, -2, 6, 0, 6, 0));
        }
        divider(palette);
        addRow(palette, tr("Свой акцентный цвет", "Custom accent color"),
                String.format(Locale.US, "#%06X", RebekkaAppearance.getSeedColor() & 0xffffff), this::chooseCustomColor);
        note(tr("Палитра Material 3 подбирается из акцента. В Telegram Design сохраняются привычные цвета Telegram; выбранная гамма остаётся для MD3.",
                "Material 3 colors are generated from the accent. Telegram Design keeps familiar Telegram colors; your palette is retained for MD3."));

        section(tr("Интерфейс", "Interface"));
        LinearLayout options = card();
        addSwitch(options, tr("Компактные чаты", "Compact chats"), tr("Меньше отступов в списке", "Less space between conversations"),
                RebekkaAppearance.isCompact(), () -> {
                    RebekkaAppearance.setCompact(!RebekkaAppearance.isCompact());
                    refreshAppearance();
                });
        divider(options);
        addSwitch(options, tr("Анимация смены дизайна", "Animate design switching"), tr("Раскрывающийся чёрный круг", "An expanding black circle"),
                RebekkaAppearance.isAnimationEnabled(), () -> {
                    RebekkaAppearance.setAnimationEnabled(!RebekkaAppearance.isAnimationEnabled());
                    fillContent();
                });
        note(tr("Свои шрифты хранятся только внутри Rebekka и никуда не отправляются. Настройки внешнего вида общие для аккаунтов на этом устройстве.",
                "Imported fonts stay inside Rebekka and are not uploaded. Appearance settings are shared by accounts on this device."));

        section(tr("Обновления", "Updates"));
        LinearLayout updates = card();
        addRow(updates, tr("Проверить обновления", "Check for updates"),
                "Rebekka " + org.telegram.messenger.BuildVars.BUILD_VERSION_STRING + " · "
                        + tr("Новая версия и описание изменений", "New versions and release notes"), () -> {
                    if (getParentActivity() != null) org.telegram.messenger.RebekkaUpdates.checkManually(getParentActivity());
                });

        LinearLayout notifications = card();
        addRow(notifications, tr("Доставка уведомлений", "Notification delivery"),
                tr("Фоновая доставка и разрешения Android", "Background delivery and Android permissions"), () -> {
                    if (getParentActivity() != null) showDialog(org.telegram.messenger.RebekkaNotificationSupport.createStatusDialog(getParentActivity()));
                });

        LinearLayout privacy = card();
        addRow(privacy, tr("Конфиденциальность Rebekka", "Rebekka privacy"),
                tr("О данных и подключении", "About data and connections"), () ->
                        showDialog(new AlertDialog.Builder(getParentActivity())
                                .setTitle(tr("Конфиденциальность Rebekka", "Rebekka privacy"))
                                .setMessage(tr("Если включены общий обход и «Обход для звонков», зашифрованный трафик обычных Telegram-звонков передаётся через сервис Rebekka. Оператор видит сетевой IP-адрес, адрес сервера Telegram, время и объём передачи, но не получает ключи и не может расшифровать содержимое разговора. Для этого не отправляются Telegram ID и метрика, подключение к панели не требуется. Чтобы отключить этот способ подключения, выключи «Обход для звонков».",
                                        "When both the main bypass and Call bypass are on, encrypted traffic for ordinary Telegram calls passes through the Rebekka service. The operator sees the network IP address, Telegram server endpoint, transfer timing and volume, but receives no call keys and cannot decrypt the conversation. No Telegram ID or metrics are sent for this connection, and panel enrollment is not required. Turn off Call bypass to disable this connection method."))
                                .setPositiveButton(tr("Понятно", "OK"), null).create()));
        scrollView.restorePosition(oldY);
        focusSearchResult();
    }

    private boolean russianSearchLanguage() {
        String language = LocaleController.getInstance().getCurrentLocale().getLanguage();
        return "ru".equals(language) || "uk".equals(language) || "be".equals(language);
    }

    private void showSearchResults() {
        if (searchContent == null || !searchExpanded) return;
        scrollView.setVisibility(View.GONE);
        searchScrollView.setVisibility(View.VISIBLE);
        searchContent.removeAllViews();
        final int margin = RebekkaAppearance.isMaterial3() ? 16 : 0;
        searchContent.setPadding(dp(margin), dp(16), dp(margin), dp(28));
        java.util.List<RebekkaSettingsSearchIndex.Entry> matches = RebekkaSettingsSearchIndex.search(
                searchQuery, org.telegram.messenger.RebekkaCallDiagnostics.isAvailable(currentAccount));
        if (RebekkaSettingsSearchIndex.normalize(searchQuery).isEmpty() || matches.isEmpty()) {
            TextView message = text(RebekkaSettingsSearchIndex.normalize(searchQuery).isEmpty()
                    ? tr("Найти функцию или раздел Rebekka", "Find a Rebekka feature or section")
                    : tr("Ничего не найдено", "No settings found"), 15,
                    color(Theme.key_windowBackgroundWhiteGrayText), false);
            message.setGravity(Gravity.CENTER);
            message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            searchContent.addView(message, LayoutHelper.createLinear(-1, -2, 24, 32, 24, 24));
        } else {
            LinearLayout results = new LinearLayout(viewContext);
            results.setOrientation(LinearLayout.VERTICAL);
            results.setBackground(shape(color(Theme.key_windowBackgroundWhite), RebekkaAppearance.isMaterial3() ? 24 : 0));
            searchContent.addView(results, LayoutHelper.createLinear(-1, -2));
            boolean russian = russianSearchLanguage();
            for (int index = 0; index < matches.size(); index++) {
                final RebekkaSettingsSearchIndex.Entry entry = matches.get(index);
                if (index > 0) divider(results);
                LinearLayout result = row(entry.title(russian), entry.path(russian), "›", null);
                result.setOnClickListener(view -> openSearchResult(entry));
                results.addView(result, LayoutHelper.createLinear(-1, -2));
            }
        }
        searchScrollView.restorePosition(0);
    }

    private void openSearchResult(RebekkaSettingsSearchIndex.Entry entry) {
        if (changingDesign || getParentActivity() == null || isFinishing()) return;
        final String title = entry.focus(russianSearchLanguage());
        actionBar.closeSearchField(); // Native search owns keyboard, clear button and back arrow.
        if (RebekkaSettingsSearchIndex.CUSTOMIZATION.equals(entry.page)) {
            presentFragment(new RebekkaCustomizationActivity(title));
        } else if (java.util.Objects.equals(featurePage, entry.page)) {
            pendingSearchFocus = title;
            focusSearchResult();
        } else {
            presentFragment(new RebekkaSettingsActivity(entry.page, title));
        }
    }

    /** Reveal the setting, never perform its click (especially switches, clear and export). */
    private void focusSearchResult() {
        if (pendingSearchFocus == null || content == null || scrollView == null) return;
        final String focusTitle = pendingSearchFocus;
        final View target = findSearchRow(content, focusTitle);
        if (target == null) return;
        final org.telegram.ui.Components.RebekkaSettingsScrollView owner = scrollView;
        owner.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                if (owner.getViewTreeObserver().isAlive()) owner.getViewTreeObserver().removeOnPreDrawListener(this);
                // onResume can rebuild rows between createView and the first layout.
                // The replacement row gets its own callback; never offset a detached descendant.
                if (owner != scrollView || !focusTitle.equals(pendingSearchFocus)
                        || findSearchRow(content, focusTitle) != target || isFinishing()) return true;
                pendingSearchFocus = null;
                Rect rect = new Rect(0, 0, target.getWidth(), target.getHeight());
                content.offsetDescendantRectToMyCoords(target, rect);
                owner.scrollTo(0, Math.max(0, rect.top - dp(16)));
                target.setPressed(true);
                target.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED);
                target.postDelayed(() -> target.setPressed(false), 700);
                return true;
            }
        });
        owner.invalidate();
    }

    private View findSearchRow(View view, String title) {
        if (title.equals(view.getTag())) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                View found = findSearchRow(group.getChildAt(index), title);
                if (found != null) return found;
            }
        }
        return null;
    }

    @Override public boolean onBackPressed(boolean invoked) {
        if (searchExpanded) {
            if (invoked) actionBar.closeSearchField();
            return false;
        }
        return super.onBackPressed(invoked);
    }

    private String pageTitle() {
        if (featurePage == null) return "Rebekka";
        switch (featurePage) {
            case "icons": return tr("Иконки Rebekka", "Rebekka icons");
            case "ghost": return tr("Режим призрака", "Ghost mode");
            case "spy": return tr("Шпион", "Spy");
            case "journal": return tr("Дополнительный журнал", "Optional journal");
            case "general": return tr("Основные", "General");
            case "chats": return tr("Чаты", "Chats");
            default: return localizedTitle();
        }
    }

    private void openPage(String page) { presentFragment(new RebekkaSettingsActivity(page)); }

    private void toggleGhostMode() {
        RebekkaPrivacy.setGhostEnabled(!RebekkaPrivacy.isGhostEnabled());
        if (getParentActivity() instanceof LaunchActivity) {
            DialogsActivity dialogs = ((LaunchActivity) getParentActivity()).getRebekkaDialogsForDrawer();
            if (dialogs != null) dialogs.refreshRebekkaGhostStatus();
        }
        fillContent();
    }

    @Override public void onResume() {
        super.onResume();
        if (content != null) fillContent();
    }

    private void fillFeaturePage() {
        switch (featurePage) {
            case "icons": fillIcons(); break;
            case "ghost": fillGhost(); break;
            case "spy": fillHistory(); break;
            case "journal": fillLegacyJournal(); break;
            case "general": fillGeneral(); break;
            case "chats": fillChats(); break;
        }
    }

    private void chooseUiMode() {
        choose("Old UI / New UI", new String[]{"New UI", "Old UI"}, RebekkaUiMode.isOldUi() ? 1 : 0, value -> {
            final boolean old = value == 1;
            if (old == RebekkaUiMode.isOldUi()) return;
            showDialog(new AlertDialog.Builder(getParentActivity()).setTitle(old ? "Old UI" : "New UI")
                    .setMessage(tr("Перестроить главный экран? Открытые экраны закроются; сообщения и настройки останутся. Приложение и сеть не перезапускаются.", "Rebuild the home screen? Open screens will close; messages and settings stay. The app and network will not restart."))
                    .setPositiveButton(tr("Применить", "Apply"), (d, which) -> {
                        RebekkaUiMode.setOldUi(old);
                        if (getParentActivity() instanceof LaunchActivity && RebekkaUiMode.apply((LaunchActivity) getParentActivity())) finishFragment(false);
                        else {
                            fillContent();
                            toast(tr("Сохранено. Применится при следующем запуске приложения.", "Saved. Applies on the next app launch."));
                        }
                    }).setNegativeButton(tr("Отмена", "Cancel"), null).create());
        });
    }

    private void fillIcons() {
        note(tr("Все 20 иконок доступны бесплатно. Этот же значок появляется в шапке настроек. Лаунчер Android может обновиться с небольшой задержкой.", "All 20 icons are free. The same icon appears in the settings header. Android launchers may cache the old icon briefly."));
        for (int start = 0; start < RebekkaIcons.getCount(); start += 3) {
            LinearLayout line = new LinearLayout(viewContext);
            for (int column = 0; column < 3; column++) {
                final int index = start + column;
                if (index >= RebekkaIcons.getCount()) {
                    line.addView(new View(viewContext), LayoutHelper.createLinear(0, 1, 1f));
                    continue;
                }
                LinearLayout tile = new LinearLayout(viewContext);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setGravity(Gravity.CENTER);
                tile.setPadding(dp(5), dp(12), dp(5), dp(12));
                boolean checked = index == RebekkaIcons.getSelectedIndex();
                tile.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(18), checked ? color(Theme.key_chat_outBubble) : Color.TRANSPARENT, color(Theme.key_listSelector)));
                ImageView image = new ImageView(viewContext);
                image.setImageDrawable(RebekkaIcons.getDrawable(viewContext, index));
                tile.addView(image, LayoutHelper.createLinear(64, 64));
                TextView label = text(String.format(Locale.US, "%02d · %s%s", index + 1, RebekkaIcons.getName(index), checked ? " ✓" : ""), 10, color(Theme.key_windowBackgroundWhiteBlackText), false);
                label.setGravity(Gravity.CENTER);
                tile.addView(label, LayoutHelper.createLinear(-1, -2, 0, 8, 0, 0));
                tile.setContentDescription("Rebekka " + (index + 1) + " " + RebekkaIcons.getName(index) + (checked ? tr(", выбрана", ", selected") : ""));
                tile.setOnClickListener(v -> {
                    if (RebekkaIcons.setSelectedIcon(index)) {
                        fillContent();
                        toast(tr("Иконка сохранена", "Icon saved"));
                    } else toast(tr("Android не смог сменить иконку", "Android could not change the icon"));
                });
                line.addView(tile, LayoutHelper.createLinear(0, -2, 1f));
            }
            content.addView(line, LayoutHelper.createLinear(-1, -2));
        }
    }

    private void fillGhost() {
        LinearLayout advanced = card();
        addRow(advanced, tr("Расширенная приватность", "Advanced privacy"), tr("Фиксация опций, чтение при реакции и параметры журнала", "Option locks, read-on-reaction and history controls"), () -> presentFragment(new RebekkaPrivacyAdvancedActivity()));
        LinearLayout master = card();
        addSwitch(master, tr("Режим призрака", "Ghost mode"), tr("Управление исходящими уведомлениями о действиях", "Control outgoing activity notifications"), RebekkaPrivacy.isGhostEnabled(), this::toggleGhostMode);
        section(tr("Что скрывать", "What to suppress"));
        LinearLayout options = card();
        addSwitch(options, tr("Не отправлять прочтение сообщений", "Do not send message read receipts"), tr("Обычные облачные чаты; локально сообщения читаются", "Ordinary cloud chats; messages are still read locally"), RebekkaPrivacy.isReadMessagesOptionEnabled(), () -> {
            RebekkaPrivacy.setReadMessagesHidden(!RebekkaPrivacy.isReadMessagesOptionEnabled()); fillContent();
        });
        divider(options);
        addSwitch(options, tr("Не отправлять прочтение историй", "Do not send story read receipts"), tr("Не отправлять запрос readStories из этого клиента", "Do not send readStories requests from this client"), RebekkaPrivacy.isReadStoriesOptionEnabled(), () -> {
            RebekkaPrivacy.setReadStoriesHidden(!RebekkaPrivacy.isReadStoriesOptionEnabled()); fillContent();
        });
        divider(options);
        addSwitch(options, tr("Не отправлять статус «онлайн»", "Do not send online status"), tr("Запрос обновления статуса отправляется как offline", "Send status updates as offline"), RebekkaPrivacy.isOnlineOptionEnabled(), () -> {
            RebekkaPrivacy.setOnlineHidden(!RebekkaPrivacy.isOnlineOptionEnabled()); fillContent();
        });
        divider(options);
        addSwitch(options, tr("Не отправлять «печатает»", "Do not send typing status"), tr("Также индикаторы записи и отправки вложений", "Also recording and attachment-upload indicators"), RebekkaPrivacy.isTypingOptionEnabled(), () -> {
            RebekkaPrivacy.setTypingHidden(!RebekkaPrivacy.isTypingOptionEnabled()); fillContent();
        });
        divider(options);
        addSwitch(options, tr("Автоматически уходить в офлайн", "Automatically go offline"), tr("При полученном собственном online-статусе; влияет и на другие ваши клиенты", "When your own online status is received; also affects your other clients"), RebekkaPrivacy.isAutoOfflineEnabled(), () -> {
            if (RebekkaPrivacy.isAutoOfflineEnabled()) { RebekkaPrivacy.setAutoOfflineEnabled(false); fillContent(); return; }
            showDialog(new AlertDialog.Builder(getParentActivity()).setTitle(tr("Автоматический офлайн", "Automatic offline"))
                    .setMessage(tr("Telegram меняет online-статус аккаунта, а не только этого устройства. Эта опция может уводить в офлайн и другие ваши клиенты. Работает только при включённом «Призраке» и не гарантирует невидимость.", "Telegram changes account-wide online status, not only this device. This option may also mark your other clients offline. Requires Ghost mode and does not guarantee invisibility."))
                    .setPositiveButton(tr("Включить", "Enable"), (d, which) -> { RebekkaPrivacy.setAutoOfflineEnabled(true); fillContent(); })
                    .setNegativeButton(tr("Отмена", "Cancel"), null).create());
        });
        divider(options);
        addSwitch(options, tr("Прочитать диалог при ответе", "Mark the dialog read when replying"), tr("Явно отправлять прочтение при обычном ответе в личном облачном чате", "Explicitly send a read receipt when replying normally in a private cloud chat"), RebekkaPrivacy.isReadOnOutgoingEnabled(), () -> {
            RebekkaPrivacy.setReadOnOutgoingEnabled(!RebekkaPrivacy.isReadOnOutgoingEnabled()); fillContent();
        });
        section(tr("Отправка сообщений", "Sending messages"));
        LinearLayout sending = card();
        addSwitch(sending, tr("Отправлять без звука по умолчанию", "Send silently by default"), tr("Обычные сообщения и пересылки без звука уведомления; независимо от «Призрака»", "Ordinary messages and forwards without notification sound; independent of Ghost mode"), RebekkaPrivacy.isSilentSendEnabled(), () -> {
            RebekkaPrivacy.setSilentSendEnabled(!RebekkaPrivacy.isSilentSendEnabled()); fillContent();
        });
        divider(sending);
        addSwitch(sending, tr("Отложить новый текст на 12 секунд", "Schedule new text 12 seconds later"), tr("Серверное расписание только для обычного текста; не локальный таймер", "Server scheduling for ordinary text only, not a local timer"), RebekkaPrivacy.isDelayedSendEnabled(), () -> {
            if (RebekkaPrivacy.isDelayedSendEnabled()) { RebekkaPrivacy.setDelayedSendEnabled(false); fillContent(); return; }
            showDialog(new AlertDialog.Builder(getParentActivity()).setTitle(tr("Отложенная отправка", "Delayed sending"))
                    .setMessage(tr("Текст сразу передаётся серверам Telegram как запланированное сообщение на +12 секунд. Он виден в «Отложенных» и может уйти даже после закрытия приложения. Это не способ скрыть сообщение от Telegram. Вложения, секретные чаты и уже заданное расписание не изменяются.", "Text is immediately sent to Telegram servers as a message scheduled for +12 seconds. It appears in Scheduled Messages and may be delivered after the app is closed. This does not hide text from Telegram. Attachments, secret chats and explicit schedules are unchanged."))
                    .setPositiveButton(tr("Включить", "Enable"), (d, which) -> { RebekkaPrivacy.setDelayedSendEnabled(true); fillContent(); })
                    .setNegativeButton(tr("Отмена", "Cancel"), null).create());
        });
        note(tr("Параметры приватности действуют только при включённом «Призраке»; настройки отправки независимы. Это не гарантия невидимости: сообщения, звонки, другие клиенты и сервер Telegram могут раскрывать активность. Секретные чаты и самоуничтожающиеся материалы не подменяются. Задержка не применяется к ответам, платным сообщениям, ботам, форумам и диалогам с неизвестным или включённым TTL.", "Privacy options require Ghost mode; sending preferences are independent. This is not a guarantee of invisibility: messages, calls, other clients and Telegram servers can reveal activity. Secret chats and expiring content are not altered. Delay does not apply to replies, paid messages, bots, forums or dialogs with unknown/enabled TTL."));
    }

    private void fillHistory() {
        LinearLayout restrictions = card();
        addSwitch(restrictions, tr("Обход ограничений каналов", "Bypass channel restrictions"),
                tr("Открывать каналы без локального окна «Недоступно»", "Open channels without the local Unavailable warning"),
                RebekkaChannelRestrictions.isEnabled(), () -> {
                    RebekkaChannelRestrictions.setEnabled(!RebekkaChannelRestrictions.isEnabled());
                    fillContent();
                });
        note(tr("Не открывает приватные и удалённые каналы или каналы, доступ к которым закрыт сервером Telegram. Проверка возраста не меняется.",
                "Does not unlock private, deleted or server-blocked channels. Age verification is unchanged."));
        content.addView(new org.telegram.ui.Components.RebekkaConversationPreview(viewContext, true), LayoutHelper.createLinear(-1, -2, 0, 0, 0, 12));
        LinearLayout options = card();
        addSwitch(options, tr("Сохранять удалённые сообщения", "Keep deleted messages"),
                tr("Оставлять уже полученное сообщение в переписке после удаления", "Keep a previously received message in the chat after deletion"), RebekkaDeletedMessages.isEnabled(), () -> {
            if (RebekkaDeletedMessages.isEnabled()) { RebekkaDeletedMessages.setEnabled(false); fillContent(); return; }
            showDialog(new AlertDialog.Builder(getParentActivity()).setTitle(tr("Включить Шпиона?", "Enable Spy?"))
                    .setMessage(tr("Rebekka будет сохранять закрытые локальные копии обычных сообщений, полученных после включения. После удаления они останутся в переписке с меткой. Ранее удалённые или никогда не полученные сообщения восстановить нельзя. Секретные чаты, защищённые и самоуничтожающиеся материалы исключены. Это не включает отдельный журнал событий.", "Rebekka will keep private local copies of ordinary messages received after enabling. After deletion they remain in the chat with a marker. Previously deleted or never received messages cannot be recovered. Secret chats, protected and expiring content are excluded. This does not enable the separate event journal."))
                    .setPositiveButton(tr("Включить", "Enable"), (d, which) -> { RebekkaDeletedMessages.setEnabled(true); fillContent(); })
                    .setNegativeButton(tr("Отмена", "Cancel"), null).create());
        });
        divider(options);
        addSwitch(options, tr("Сохранять сообщения ботов", "Keep bot messages"), tr("Только если включено сохранение удалённых сообщений", "Only while keeping deleted messages is enabled"), RebekkaDeletedMessages.isSaveBotsEnabled(), () -> {
            RebekkaDeletedMessages.setSaveBotsEnabled(!RebekkaDeletedMessages.isSaveBotsEnabled()); fillContent();
        });
        divider(options);
        final String[] retention = {tr("Никогда не очищать", "Never clear"), tr("12 месяцев", "12 months"), tr("6 месяцев", "6 months"), tr("3 месяца", "3 months"), tr("1 месяц", "1 month"), tr("1 неделя", "1 week")};
        addRow(options, tr("Хранить удалённые сообщения", "Keep deleted messages for"), retention[RebekkaDeletedMessages.getRetention()], () ->
                choose(tr("Срок после удаления", "Time since deletion"), retention, RebekkaDeletedMessages.getRetention(), index -> {
                    if (index == 0 || index < RebekkaDeletedMessages.getRetention()) {
                        RebekkaDeletedMessages.setRetention(index); fillContent(); return;
                    }
                    showDialog(new AlertDialog.Builder(getParentActivity()).setTitle(tr("Сократить срок хранения?", "Shorten retention?"))
                            .setMessage(tr("Копии, которые уже старше выбранного срока с момента удаления, будут очищены. Это нельзя отменить.", "Copies already older than the selected period since deletion will be cleared. This cannot be undone."))
                            .setPositiveButton(tr("Применить", "Apply"), (d, which) -> { RebekkaDeletedMessages.setRetention(index); fillContent(); })
                            .setNegativeButton(tr("Отмена", "Cancel"), null).create());
                }));
        note(tr("Срок считается с момента удаления, а не получения. «Никогда» не задаёт срок очистки. Выключение Шпиона останавливает новые снимки, но не скрывает уже сохранённые удаления. Файлы вложений не копируются в базу Шпиона: их доступность зависит от кэша и Telegram.", "The period starts at deletion, not receipt. Never sets no expiry. Turning Spy off stops new snapshots but keeps saved deletions visible. Attachment files are not copied into Spy's database: availability depends on the cache and Telegram."));

        section(tr("Вид удалённых сообщений", "Deleted message appearance"));
        LinearLayout appearance = card();
        addSwitch(appearance, tr("Полупрозрачные сообщения", "Semi-transparent messages"), tr("Прозрачность удалённого пузыря: 70%", "Deleted bubble opacity: 70%"), RebekkaDeletedStyle.dim(), () -> {
            RebekkaDeletedStyle.setDim(!RebekkaDeletedStyle.dim()); fillContent();
        });
        divider(appearance);
        String[] markers = {tr("Без значка", "No icon"), tr("Корзина", "Trash bin"), tr("Крестик", "Cross"), tr("Перечёркнутый глаз", "Crossed eye")};
        addRow(appearance, tr("Значок удаления", "Deletion icon"), markers[RebekkaDeletedStyle.marker()], () ->
                choose(tr("Значок удаления", "Deletion icon"), markers, RebekkaDeletedStyle.marker(), index -> { RebekkaDeletedStyle.setMarker(index); fillContent(); }));
        LinearLayout markerPreview = new LinearLayout(viewContext);
        for (int marker = 0; marker < RebekkaDeletedStyle.MARKER_COUNT; marker++) {
            final int value = marker;
            View preview = new View(viewContext) {
                final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
                final android.graphics.Path path = new android.graphics.Path();
                final android.graphics.RectF rect = new android.graphics.RectF();
                @Override protected void onDraw(Canvas canvas) {
                    paint.setStyle(Paint.Style.FILL);
                    if (value == RebekkaDeletedStyle.marker()) { paint.setColor(color(Theme.key_chat_outBubble)); canvas.drawRoundRect(0, 0, getWidth(), getHeight(), dp(12), dp(12), paint); }
                    paint.setColor(RebekkaDeletedStyle.resolvedColor(color(Theme.key_windowBackgroundWhiteBlackText)));
                    if (value == 0) { paint.setTextSize(dp(22)); paint.setTextAlign(Paint.Align.CENTER); canvas.drawText("—", getWidth() / 2f, getHeight() / 2f + dp(7), paint); }
                    else RebekkaDeletedStyle.drawMarker(canvas, (getWidth() - dp(22)) / 2f, (getHeight() - dp(22)) / 2f, dp(22), value, paint, path, rect);
                }
            };
            preview.setContentDescription(markers[marker]);
            preview.setOnClickListener(v -> { RebekkaDeletedStyle.setMarker(value); fillContent(); });
            markerPreview.addView(preview, LayoutHelper.createLinear(0, 48, 1f, 3, 4, 3, 8));
        }
        appearance.addView(markerPreview, LayoutHelper.createLinear(-1, -2, 12, 0, 12, 0));
        divider(appearance);
        addRow(appearance, tr("Цвет значка", "Icon color"), RebekkaDeletedStyle.color() == 0 ? tr("Цвет темы", "Theme color") : String.format(Locale.US, "#%06X", RebekkaDeletedStyle.color() & 0xffffff), null);
        for (int row = 0; row < 2; row++) {
            LinearLayout colors = new LinearLayout(viewContext);
            for (int column = 0; column < 4; column++) {
                final int value = RebekkaDeletedStyle.COLORS[row * 4 + column];
                TextView swatch = text(value == RebekkaDeletedStyle.color() ? "✓" : value == 0 ? "A" : "", 19, value == 0 ? color(Theme.key_windowBackgroundWhiteBlackText) : Color.WHITE, true);
                swatch.setGravity(Gravity.CENTER);
                swatch.setBackground(shape(value == 0 ? color(Theme.key_windowBackgroundGray) : value, 18));
                swatch.setContentDescription(value == 0 ? tr("Цвет темы", "Theme color") : String.format(Locale.US, "#%06X", value & 0xffffff));
                swatch.setOnClickListener(v -> { RebekkaDeletedStyle.setColor(value); fillContent(); });
                colors.addView(swatch, LayoutHelper.createLinear(0, 38, 1f, 8, 5, 8, 5));
            }
            appearance.addView(colors, LayoutHelper.createLinear(-1, -2, 10, 0, 10, 6));
        }
        divider(appearance);
        addSwitch(appearance, tr("Одноцветные ответы", "Plain-color replies"), tr("Без пользовательских цветных полос и эмодзи в ответах", "No custom multicolor bars or emoji in replies"), RebekkaDeletedStyle.plainReplies(), () -> {
            RebekkaDeletedStyle.setPlainReplies(!RebekkaDeletedStyle.plainReplies()); fillContent();
        });
        section(tr("Данные на устройстве", "On-device data"));
        LinearLayout data = card();
        addRow(data, tr("Очистить сохранённые удаления", "Clear saved deletions"), tr("Только текущий аккаунт · без удаления в Telegram", "Current account only · no deletion on Telegram"), () -> {
            final int account = currentAccount;
            final long owner = org.telegram.messenger.UserConfig.getInstance(account).getClientUserId();
            if (owner <= 0) { toast(tr("Сначала войдите в аккаунт", "Sign in first")); return; }
            showDialog(new AlertDialog.Builder(getParentActivity()).setTitle(tr("Очистить сохранённые удаления?", "Clear saved deletions?"))
                    .setMessage(tr("Локальные копии удалённых сообщений этого аккаунта будут стёрты. Это нельзя отменить.", "Local copies of this account's deleted messages will be erased. This cannot be undone."))
                    .setPositiveButton(tr("Очистить", "Clear"), (d, which) -> {
                        if (org.telegram.messenger.UserConfig.getInstance(account).getClientUserId() != owner) return;
                        RebekkaDeletedMessages.clearRetainedAsync(account, () -> {
                            if (!isFinishing() && currentAccount == account && org.telegram.messenger.UserConfig.getInstance(account).getClientUserId() == owner) {
                                toast(tr("Сохранённые удаления очищены", "Saved deletions cleared")); fillContent();
                            }
                        });
                    }).setNegativeButton(tr("Отмена", "Cancel"), null).create());
        });
        divider(data);
        addRow(data, tr("Дополнительный журнал", "Optional journal"), tr("Прежний отдельный журнал событий · не заменяет удалённые сообщения", "Legacy separate event journal · not the deleted-message view"), () -> openPage("journal"));
    }

    private void fillLegacyJournal() {
        LinearLayout options = card();
        addRow(options, tr("Параметры и импорт базы", "History options and import"), tr("Типы событий, импорт JSON и сведения о происхождении записей", "Event types, JSON import and record provenance"), () -> presentFragment(new RebekkaPrivacyAdvancedActivity()));
        divider(options);
        addSwitch(options, tr("Локальная история сообщений", "Local message history"), tr("Запоминать полученный текст и наблюдаемые правки/удаления", "Remember received text and observed edits/deletions"), RebekkaHistory.isEnabled(), () -> {
            if (RebekkaHistory.isEnabled()) { RebekkaHistory.setEnabled(false); fillContent(); return; }
            showDialog(new AlertDialog.Builder(getParentActivity()).setTitle(tr("Включить локальную историю?", "Enable local history?"))
                    .setMessage(tr("Текст новых входящих облачных сообщений будет храниться в закрытой папке Rebekka до 7 дней. Уже удалённые и никогда не полученные сообщения восстановить нельзя. Секретные чаты, одноразовые и TTL-материалы исключены.", "New incoming cloud-message text will be stored in Rebekka's private directory for up to 7 days. Already-deleted or never-received messages cannot be recovered. Secret chats, one-shot and TTL content are excluded."))
                    .setPositiveButton(tr("Включить", "Enable"), (d, which) -> { RebekkaHistory.setEnabled(true); fillContent(); })
                    .setNegativeButton(tr("Отмена", "Cancel"), null).create());
        });
        divider(options);
        addRow(options, tr("Обновить журнал", "Refresh history"), tr("Только текущий аккаунт", "Current account only"), this::fillContent);
        divider(options);
        addRow(options, tr("Экспорт журнала в JSON", "Export history as JSON"), exportingHistory ? tr("Сохранение…", "Saving…") : tr("Только текущий аккаунт · файл без шифрования", "Current account only · unencrypted file"), this::exportHistory);
        divider(options);
        addRow(options, tr("Очистить локальную историю", "Clear local history"), tr("Не удаляет сообщения в Telegram", "Does not delete Telegram messages"), () -> showDialog(new AlertDialog.Builder(getParentActivity())
                .setTitle(tr("Очистить историю на этом устройстве?", "Clear this device's history?"))
                .setMessage(tr("Сохранённые версии и журнал всех локальных аккаунтов будут удалены. Это действие нельзя отменить.", "Saved revisions and history for all local accounts will be removed. This cannot be undone."))
                .setPositiveButton(tr("Очистить", "Clear"), (d, which) -> RebekkaHistory.clear(() -> {
                    toast(tr("Локальная история очищена", "Local history cleared"));
                    if (content != null && !isFinishing()) fillContent();
                }))
                .setNegativeButton(tr("Отмена", "Cancel"), null).create()));
        note(tr("Выключение останавливает новые записи, но не стирает журнал. Хранение: до 500 событий и 500 снимков текста, 512 КиБ, 7 дней при обращении к журналу. Экспорт и импорт выполняются вручную. Скрытые сервером сведения не раскрываются; вложения не копируются.", "Turning this off stops new recording but does not clear history. Storage: 500 events and 500 snapshots, 512 KiB; older than 7 days is removed when history is accessed. Export and import are manual. Hidden server data is not revealed; attachments are not copied."));
        section(tr("Последние события", "Recent events"));
        LinearLayout journal = card();
        TextView loading = text(tr("Загрузка…", "Loading…"), 13, color(Theme.key_windowBackgroundWhiteGrayText), false);
        journal.addView(loading, LayoutHelper.createLinear(-1, -2, 16, 16, 16, 16));
        final int journalAccount = currentAccount;
        final long journalOwner = org.telegram.messenger.UserConfig.getInstance(journalAccount).getClientUserId();
        Utilities.globalQueue.postRunnable(() -> {
            java.util.List<RebekkaHistory.Entry> entries = RebekkaHistory.getRecent(journalAccount, 40);
            AndroidUtilities.runOnUIThread(() -> {
                if (isFinishing() || journal.getParent() == null || currentAccount != journalAccount
                        || org.telegram.messenger.UserConfig.getInstance(journalAccount).getClientUserId() != journalOwner) return;
                journal.removeAllViews();
                if (entries.isEmpty()) {
                    TextView empty = text(tr("Пока пусто. Записываются только новые сообщения, полученные после включения.", "Nothing yet. Only new messages received after enabling are recorded."), 13, color(Theme.key_windowBackgroundWhiteGrayText), false);
                    journal.addView(empty, LayoutHelper.createLinear(-1, -2, 16, 16, 16, 16));
                }
                for (RebekkaHistory.Entry entry : entries) {
                    String event = "edited".equals(entry.event) ? tr("Правка", "Edited") : "deleted".equals(entry.event) ? tr("Удаление", "Deleted") : "read_observed".equals(entry.event) ? tr("Наблюдалось прочтение", "Read observed") : "online_observed".equals(entry.event) ? tr("Наблюдался статус", "Status observed") : tr("Получено", "Received");
                    if ("imported".equals(entry.origin)) event = tr("Импорт · ", "Imported · ") + event;
                    String body = (entry.before == null || entry.before.isEmpty() ? "" : entry.before + "\n→\n") + (entry.after == null ? "" : entry.after);
                    String title = event + " · " + entry.dialogId + "/" + entry.messageId + " · " + android.text.format.DateFormat.format("dd.MM HH:mm", entry.timestamp);
                    LinearLayout item = row(title, body, null, null);
                    journal.addView(item, LayoutHelper.createLinear(-1, -2));
                    divider(journal);
                }
            });
        });
    }

    private void fillGeneral() {
        section(tr("Перевод сообщений", "Message translation"));
        LinearLayout translation = card();
        TranslateController translator = MessagesController.getInstance(currentAccount).getTranslateController();
        addSwitch(translation, tr("Показывать кнопку «Перевести»", "Show Translate button"), tr("Штатный перевод Telegram в меню сообщения", "Telegram's native message-menu translation"), translator.isContextTranslateEnabled(), () -> {
            translator.setContextTranslateEnabled(!translator.isContextTranslateEnabled()); fillContent();
        });
        divider(translation);
        addSwitch(translation, tr("Переводить чаты целиком", "Translate entire chats"), tr("Штатная функция Telegram: серверная проверка Premium сохраняется", "Native Telegram feature: server Premium checks are retained"), translator.isChatTranslateEnabled(), () -> {
            translator.setChatTranslateEnabled(!translator.isChatTranslateEnabled()); fillContent();
        });
        divider(translation);
        addRow(translation, tr("Не переводить языки", "Do not translate languages"), tr("Языки-исключения для кнопки перевода и чатов", "Excluded languages for message and chat translation"), () -> presentFragment(new RestrictedLanguagesSelectActivity()));
        note(tr("Провайдер: Telegram. Отдельный Vosk/сторонний переводчик не подключается этим переключателем.", "Provider: Telegram. This switch does not enable Vosk or a third-party translation service."));
        section(tr("Основные", "General"));
        LinearLayout general = card();
        featureSwitch(general, tr("Отключить округление чисел", "Use exact numbers"), "1.2K → 1 234", "exactNumbers");
        divider(general);
        featureSwitch(general, tr("Показывать секунды", "Show seconds"), "12:34 → 12:34:56", "showSeconds");
        divider(general);
        addSwitch(general, tr("Вибрация интерфейса", "Interface haptics"), tr("Тактильные отклики интерфейса; уведомления и звонки настраиваются отдельно", "Interface feedback; notification and call vibrations are configured separately"), RebekkaFeatures.haptics(), () -> {
            RebekkaFeatures.set("disableHaptics", RebekkaFeatures.haptics()); fillContent();
        });
        divider(general);
        featureSwitch(general, tr("Фильтр Zalgo", "Zalgo filter"), tr("Ограничивает чрезмерные комбинируемые знаки в отображаемых именах и сообщениях. Исходный текст и ссылки сохраняются", "Limits excessive combining marks in displayed names and messages. Original text and links are preserved"), "filterZalgo");
        section(tr("Профиль", "Profile"));
        LinearLayout profile = card();
        featureSwitch(profile, tr("Скрыть номер телефона локально", "Hide phone number locally"), tr("Профиль и меню этого клиента. Не меняет серверную приватность; редактор номера остаётся доступен", "Profiles and this client's menu. Does not change server privacy; phone editing remains available"), "hidePhone");
        divider(profile);
        addRow(profile, tr("Показывать ID и DC", "Show ID and DC"), new String[]{tr("Выключено", "Off"), "Telegram API", "Bot API"}[RebekkaFeatures.profileIds()], () -> choose(tr("Формат ID", "ID format"), new String[]{tr("Выключено", "Off"), "Telegram API", "Bot API"}, RebekkaFeatures.profileIds(), value -> {
            RebekkaFeatures.setProfileIds(value); refreshAppearance();
        }));
        note(tr("DC — известный сервер хранения аватара, если он доступен, не скрытый домашний DC аккаунта. Bot API: −ID группы и −100… для каналов/супергрупп.", "DC is the known avatar storage server when available, not the account's hidden home DC. Bot API: negative group IDs and −100… for channels/supergroups."));
        LinearLayout media = card();
        addRow(media, tr("Скорость загрузки и камера", "Transfers and camera"), tr("Настройки реальных потоков загрузки и видеосообщений", "Actual transfer concurrency and video-message controls"), () -> presentFragment(new RebekkaMediaSettingsActivity()));
        section(tr("Карты", "Maps"));
        LinearLayout maps = card();
        addSwitch(maps, tr("Открывать точки в Яндекс Картах", "Open locations in Yandex Maps"), tr("Кнопка внешней карты открывает выбранную точку в приложении или на сайте Яндекса", "The external-map button opens the selected location in the Yandex app or website"), RebekkaFeatures.yandexMaps(), () -> {
            if (RebekkaFeatures.yandexMaps()) { RebekkaFeatures.set("yandexMaps", false); fillContent(); return; }
            showDialog(new AlertDialog.Builder(getParentActivity()).setTitle(tr("Яндекс Карты", "Yandex Maps"))
                    .setMessage(tr("При открытии карты координаты точки передаются Яндексу. При построении маршрута также передаётся ваша текущая геопозиция, если она доступна. Действуют условия Яндекс Карт. Встроенная карта Telegram не заменяется SDK без API-ключа.", "Opening a map sends the point's coordinates to Yandex. Directions also send your current location when available. Yandex Maps terms apply. Telegram's embedded map is not replaced by an SDK without an API key."))
                    .setPositiveButton(tr("Включить", "Enable"), (d, which) -> { RebekkaFeatures.set("yandexMaps", true); fillContent(); })
                    .setNeutralButton(tr("Условия", "Terms"), (d, which) -> org.telegram.messenger.browser.Browser.openUrl(getParentActivity(), "https://yandex.ru/legal/maps_termsofuse/"))
                    .setNegativeButton(tr("Отмена", "Cancel"), null).create());
        });
        note(tr("Это открытие точек через Яндекс, не замена интерактивного провайдера карт, геокодера или отправки геопозиции. Эти части требуют отдельной интеграции.", "This opens locations in Yandex, not a replacement for the embedded interactive map, geocoder or location sending. Those require separate integration."));
    }

    private void fillChats() {
        content.addView(new org.telegram.ui.Components.RebekkaConversationPreview(viewContext, false), LayoutHelper.createLinear(-1, -2, 0, 0, 0, 12));
        section(tr("Стикеры и эмодзи", "Stickers and emoji"));
        LinearLayout stickers = card();
        addRow(stickers, tr("Размер стикеров", "Sticker size"), RebekkaFeatures.getStickerScalePercent() + "%", () -> choose(tr("Размер стикеров", "Sticker size"), new String[]{"60%", "80%", "100%", "120%"}, (RebekkaFeatures.getStickerScalePercent() - 60) / 20, selected -> {
            RebekkaFeatures.setStickerScalePercent(60 + 20 * selected); refreshAppearance();
        }));
        divider(stickers);
        featureSwitch(stickers, tr("Скрыть время на стикерах", "Hide sticker timestamps"), tr("Не влияет на обычные сообщения", "Does not affect ordinary messages"), "hideStickerTime");
        divider(stickers);
        featureSwitch(stickers, tr("Скрыть реакции", "Hide reactions"), tr("Реакции под сообщениями, выбор в меню и отправка двойным нажатием скрыты локально. Серверные реакции не удаляются", "Locally hides message reactions, the menu picker and double-tap sending. Server reactions are not deleted"), "hideReactions");
        divider(stickers);
        addSwitch(stickers, tr("Системные эмодзи", "System emoji"), tr("Рендеринг эмодзи Android", "Use Android emoji rendering"), SharedConfig.useSystemEmoji, () -> {
            SharedConfig.useSystemEmoji = !SharedConfig.useSystemEmoji;
            MessagesController.getGlobalMainSettings().edit().putBoolean("useSystemEmoji", SharedConfig.useSystemEmoji).apply(); refreshAppearance();
        });
        divider(stickers);
        addRow(stickers, tr("Быстрая реакция", "Quick reaction"), tr("Штатный выбор реакции по двойному нажатию", "Native double-tap reaction picker"), () -> presentFragment(new ReactionsDoubleTapManageActivity()));
        divider(stickers);
        addRow(stickers, tr("Стикеры и наборы", "Stickers and packs"), tr("Штатный менеджер установленных стикеров", "Native installed-sticker manager"), () -> presentFragment(new StickersActivity(0, null)));
        section(tr("Двойное нажатие и сообщения", "Double tap and messages"));
        LinearLayout actions = card();
        String[] tapNames = {tr("Реакция", "Reaction"), tr("Ответить", "Reply"), tr("Копировать текст", "Copy text"), tr("Ничего", "Nothing")};
        addRow(actions, tr("Входящие сообщения", "Incoming messages"), tapNames[RebekkaFeatures.doubleTapAction(false)], () -> choose(tr("Двойное нажатие: входящие", "Double tap: incoming"), tapNames, RebekkaFeatures.doubleTapAction(false), value -> {
            RebekkaFeatures.setDoubleTapAction(false, value); fillContent();
        }));
        divider(actions);
        addRow(actions, tr("Исходящие сообщения", "Outgoing messages"), tapNames[RebekkaFeatures.doubleTapAction(true)], () -> choose(tr("Двойное нажатие: исходящие", "Double tap: outgoing"), tapNames, RebekkaFeatures.doubleTapAction(true), value -> {
            RebekkaFeatures.setDoubleTapAction(true, value); fillContent();
        }));
        divider(actions);
        featureSwitch(actions, tr("Скрыть боковую кнопку пересылки", "Hide side forward button"), tr("Пересылка из меню остаётся доступна; служебные кнопки обсуждения не скрываются", "Menu forwarding stays available; discussion action buttons stay visible"), "hideForwardButton");
        divider(actions);
        featureSwitch(actions, tr("Значок вместо «изменено»", "Icon instead of Edited"), tr("Карандаш рядом со временем обычного изменённого сообщения", "A pencil beside the time of an ordinary edited message"), "editedIcon");
        section(tr("Камера и фото", "Camera and photos"));
        LinearLayout camera = card();
        addRow(camera, tr("Камера, загрузки и недавние стикеры", "Camera, transfers and recent stickers"), tr("Расширенные параметры", "Advanced controls"), () -> presentFragment(new RebekkaMediaSettingsActivity()));
        divider(camera);
        addRow(camera, tr("Камера видеосообщений", "Video-message camera"), SharedConfig.isUsingCamera2(currentAccount) ? "Camera 2" : "Camera 1", () -> choose(tr("Камера видеосообщений", "Video-message camera"), new String[]{"Camera 1", "Camera 2"}, SharedConfig.isUsingCamera2(currentAccount) ? 1 : 0, selected -> {
            if (SharedConfig.isUsingCamera2(currentAccount) != (selected == 1)) SharedConfig.toggleUseCamera2(currentAccount);
            fillContent();
        }));
        divider(camera);
        addSwitch(camera, tr("Всегда отправлять фото в HD", "Send photos in HD by default"), tr("Используется штатная отправка HD-фото", "Uses Telegram's native HD-photo sending"), SharedConfig.photoHighQualityDefault, () -> {
            SharedConfig.photoHighQualityDefault = !SharedConfig.photoHighQualityDefault;
            MessagesController.getGlobalMainSettings().edit().putBoolean("photoHighQualityDefault", SharedConfig.photoHighQualityDefault).apply(); fillContent();
        });
        section(tr("Локальные функции", "Local features"));
        LinearLayout local = card();
        local.addView(row(tr("Без рекламы Telegram", "No Telegram ads"), tr("Включено всегда", "Always enabled"), null, null), LayoutHelper.createLinear(-1, -2));
        divider(local);
        addRow(local, tr("Работа в фоне", "Background operation"), tr("Открыть системные настройки батареи Android", "Open Android battery settings"), () -> {
            try { startActivityForResult(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), 7450); }
            catch (Exception error) { toast(tr("Настройки батареи недоступны", "Battery settings unavailable")); }
        });
        section(tr("Папки и оформление чатов", "Folders and chat appearance"));
        LinearLayout nativeSettings = card();
        addRow(nativeSettings, tr("Папки с чатами", "Chat folders"), tr("Штатное редактирование и синхронизация папок", "Native folder editing and synchronization"), () -> presentFragment(new FiltersSetupActivity()));
        divider(nativeSettings);
        addRow(nativeSettings, tr("Обои и оформление сообщений", "Wallpaper and messages"), tr("Штатные настройки Telegram", "Native Telegram settings"), () -> presentFragment(new ThemeActivity(ThemeActivity.THEME_TYPE_BASIC)));
        divider(nativeSettings);
        addRow(nativeSettings, tr("Обои с устройства · GIF и видео", "Device wallpapers · GIF and video"), tr("Фото и анимация из галереи", "Photos and animation from your gallery"), () -> RebekkaLocalMediaActivity.showSettings(this));
    }

    private void featureSwitch(LinearLayout card, String title, String detail, String key) {
        addSwitch(card, title, detail, RebekkaFeatures.get(key), () -> {
            RebekkaFeatures.set(key, !RebekkaFeatures.get(key));
            refreshAppearance();
        });
    }

    private void chooseTheme() {
        String[] labels = {tr("Как на устройстве", "Follow system"), tr("Светлая", "Light"), tr("Тёмная", "Dark")};
        choose(tr("Тема приложения", "App theme"), labels, RebekkaAppearance.getThemeMode(), selected -> {
            RebekkaAppearance.setThemeMode(selected);
            refreshAppearance();
        });
    }

    private void chooseFont() {
        String[] values = {"unbounded", "roboto", "system", "custom"};
        String custom = RebekkaAppearance.getCustomFontName();
        String[] labels = custom == null || custom.isEmpty()
                ? new String[]{"Unbounded", "Material 3 · Roboto", tr("Системный", "System")}
                : new String[]{"Unbounded", "Material 3 · Roboto", tr("Системный", "System"), custom};
        int selected = 0;
        for (int i = 0; i < labels.length; i++) if (values[i].equals(RebekkaAppearance.getFont())) selected = i;
        choose(tr("Шрифт приложения", "App font"), labels, selected, index -> {
            RebekkaAppearance.setFont(values[index]);
            refreshAppearance();
        });
    }

    private interface Selection { void select(int index); }

    private void choose(String title, String[] labels, int selected, Selection selection) {
        CharSequence[] items = new CharSequence[labels.length];
        for (int i = 0; i < labels.length; i++) items[i] = (i == selected ? "✓  " : "     ") + labels[i];
        showDialog(new AlertDialog.Builder(getParentActivity()).setTitle(title).setItems(items,
                (dialog, which) -> selection.select(which)).setNegativeButton(tr("Отмена", "Cancel"), null).create());
    }

    private void importFont() {
        if (importingFont) return;
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(intent, REQUEST_FONT);
        } catch (Exception e) {
            FileLog.e(e);
            toast(tr("Не удалось открыть выбор файла", "Could not open the file picker"));
        }
    }

    private void exportHistory() {
        if (exportingHistory || historyExportAccount >= 0 || getParentActivity() == null) return;
        final int account = currentAccount;
        final long owner = org.telegram.messenger.UserConfig.getInstance(account).getClientUserId();
        if (owner <= 0) { toast(tr("Сначала войдите в аккаунт", "Sign in first")); return; }
        showDialog(new AlertDialog.Builder(getParentActivity()).setTitle(tr("Экспорт локальной истории", "Export local history"))
                .setMessage(tr("JSON содержит полученный текст сообщений, правки, удаления и идентификаторы текущего аккаунта. Файл не зашифрован. Выбранный облачный диск получит эти данные. Храните файл приватно; его копии не удаляются при очистке журнала Rebekka.", "JSON contains received message text, edits, deletions and identifiers for the current account. The file is unencrypted. A chosen cloud drive receives this data. Keep it private; clearing Rebekka history does not delete exported copies."))
                .setPositiveButton(tr("Выбрать файл", "Choose file"), (d, which) -> {
                    if (org.telegram.messenger.UserConfig.getInstance(account).getClientUserId() != owner) {
                        toast(tr("Аккаунт изменился. Повторите экспорт.", "Account changed. Start export again.")); return;
                    }
                    try {
                        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                        intent.addCategory(Intent.CATEGORY_OPENABLE);
                        intent.setType("application/json");
                        intent.putExtra(Intent.EXTRA_TITLE, "Rebekka-history-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new java.util.Date()) + ".json");
                        intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                        historyExportAccount = account;
                        historyExportOwner = owner;
                        startActivityForResult(intent, REQUEST_HISTORY_EXPORT);
                    } catch (Exception failure) {
                        historyExportAccount = -1;
                        historyExportOwner = 0;
                        toast(tr("Не удалось открыть выбор файла", "Could not open the file picker"));
                    }
                }).setNegativeButton(tr("Отмена", "Cancel"), null).create());
    }

    private void finishHistoryExport(int resultCode, Intent data) {
        final int account = historyExportAccount;
        final long owner = historyExportOwner;
        historyExportAccount = -1;
        historyExportOwner = 0;
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null || account < 0 || exportingHistory || getParentActivity() == null) return;
        if (owner <= 0 || org.telegram.messenger.UserConfig.getInstance(account).getClientUserId() != owner) {
            toast(tr("Аккаунт изменился. Экспорт отменён.", "Account changed. Export cancelled.")); return;
        }
        final Uri uri = data.getData();
        final Context context = getParentActivity().getApplicationContext();
        exportingHistory = true;
        fillContent();
        RebekkaHistory.exportCurrentAccountAsync(account, (bytes, error) -> {
            if (error != null || bytes == null || org.telegram.messenger.UserConfig.getInstance(account).getClientUserId() != owner) {
                exportingHistory = false;
                if (getParentActivity() != null && !isFinishing()) {
                    fillContent();
                    toast(tr("Не удалось экспортировать журнал. Проверьте аккаунт и повторите.", "Could not export history. Check your account and retry."));
                }
                return;
            }
            Utilities.globalQueue.postRunnable(() -> {
                boolean written = false;
                try {
                    if (org.telegram.messenger.UserConfig.getInstance(account).getClientUserId() != owner) throw new IllegalStateException("Account changed");
                    try (java.io.OutputStream stream = context.getContentResolver().openOutputStream(uri, "wt")) {
                        if (stream == null) throw new java.io.IOException("Missing output stream");
                        stream.write(bytes);
                        stream.flush();
                    }
                    written = true;
                } catch (Exception failure) {
                    // Neither message contents nor provider URI belong in diagnostic logs.
                }
                final boolean succeeded = written;
                java.util.Arrays.fill(bytes, (byte) 0);
                AndroidUtilities.runOnUIThread(() -> {
                    exportingHistory = false;
                    if (getParentActivity() == null || isFinishing()) return;
                    fillContent();
                    toast(succeeded ? tr("Журнал сохранён в выбранный файл", "History saved to the chosen file") : tr("Не удалось записать файл. Проверьте выбранное хранилище.", "Could not write the file. Check the chosen storage."));
                });
            });
        });
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        super.onActivityResultFragment(requestCode, resultCode, data);
        if (requestCode == REQUEST_HISTORY_EXPORT) { finishHistoryExport(resultCode, data); return; }
        if (requestCode != REQUEST_FONT || resultCode != Activity.RESULT_OK || data == null || data.getData() == null || importingFont || getParentActivity() == null) return;
        final Uri uri = data.getData();
        final Context context = getParentActivity().getApplicationContext();
        importingFont = true;
        fillContent();
        Utilities.globalQueue.postRunnable(() -> {
            boolean succeeded;
            String failure = null;
            try {
                RebekkaAppearance.importFont(context, uri);
                succeeded = true;
            } catch (Exception exception) {
                FileLog.e(exception);
                succeeded = false;
                failure = exception.getMessage();
            }
            final boolean imported = succeeded;
            final String error = failure;
            AndroidUtilities.runOnUIThread(() -> {
                importingFont = false;
                if (getParentActivity() == null || isFinishing()) return;
                if (imported) {
                    refreshAppearance();
                    toast(tr("Шрифт сохранён на этом устройстве", "Font saved on this device"));
                } else {
                    fillContent();
                    toast(error == null || error.isEmpty() ? tr("Не удалось загрузить шрифт", "Could not import the font") : error);
                }
            });
        });
    }

    private void chooseTextScale() {
        LinearLayout box = new LinearLayout(viewContext);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), dp(16));
        TextView preview = text("Aa Бб Ёё · " + Math.round(RebekkaAppearance.getTextScale() * 100) + "%", 18, color(Theme.key_dialogTextBlack), false);
        org.telegram.ui.Components.RebekkaViewAppearance.excludeScale(preview);
        preview.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18 * RebekkaAppearance.getTextScale());
        box.addView(preview, LayoutHelper.createLinear(-1, -2, 0, 0, 0, 20));
        SeekBar slider = new SeekBar(viewContext);
        slider.setMax(6);
        slider.setProgress(Math.round((RebekkaAppearance.getTextScale() - .9f) / .05f));
        slider.setContentDescription(tr("Размер текста, от 90 до 120 процентов", "Text size, 90 to 120 percent"));
        box.addView(slider, LayoutHelper.createLinear(-1, 48));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float scale = .9f + progress * .05f;
                preview.setText("Aa Бб Ёё · " + Math.round(scale * 100) + "%");
                preview.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18 * scale);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });
        showDialog(new AlertDialog.Builder(getParentActivity()).setTitle(tr("Размер текста", "Text size")).setView(box)
                .setPositiveButton(tr("Применить", "Apply"), (dialog, which) -> {
                    RebekkaAppearance.setTextScale(.9f + slider.getProgress() * .05f);
                    refreshAppearance();
                }).setNegativeButton(tr("Отмена", "Cancel"), null).create());
    }

    private void chooseCustomColor() {
        LinearLayout box = new LinearLayout(viewContext);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(4), dp(24), dp(12));
        TextView sample = text(tr("Акцентный цвет", "Accent color"), 16, Color.WHITE, true);
        sample.setGravity(Gravity.CENTER);
        sample.setBackground(shape(RebekkaAppearance.getSeedColor(), 16));
        box.addView(sample, LayoutHelper.createLinear(-1, 64, 0, 0, 0, 16));
        EditText input = new EditText(viewContext);
        input.setSingleLine(true);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        input.setTextColor(color(Theme.key_dialogTextBlack));
        input.setHintTextColor(color(Theme.key_dialogTextGray));
        input.setTypeface(Typeface.MONOSPACE);
        input.setHint("#6750A4");
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(7)});
        input.setText(String.format(Locale.US, "#%06X", RebekkaAppearance.getSeedColor() & 0xffffff));
        input.setContentDescription(tr("Цвет в формате HEX, шесть цифр", "HEX color, six digits"));
        box.addView(input, LayoutHelper.createLinear(-1, 52));
        TextView hint = text(tr("Например: #6750A4. Прозрачность не используется.", "For example: #6750A4. Transparency is not used."), 12, color(Theme.key_dialogTextGray), false);
        box.addView(hint, LayoutHelper.createLinear(-1, -2, 0, 8, 0, 0));
        AlertDialog dialog = new AlertDialog.Builder(getParentActivity()).setTitle(tr("Свой цвет", "Custom color")).setView(box)
                .setPositiveButton(tr("Применить", "Apply"), (d, which) -> {
                    Integer value = parseColor(input.getText().toString());
                    if (value != null) {
                        RebekkaAppearance.setSeedColor(value);
                        refreshAppearance();
                    }
                }).setNegativeButton(tr("Отмена", "Cancel"), null).create();
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                Integer value = parseColor(s.toString());
                View positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                if (positive != null) { positive.setEnabled(value != null); positive.setAlpha(value == null ? .45f : 1f); }
                input.setError(value == null ? tr("Нужно 6 символов: 0–9, A–F", "Use six digits: 0–9, A–F") : null);
                if (value != null) {
                    sample.setBackground(shape(value, 16));
                    double luma = Color.red(value) * .299 + Color.green(value) * .587 + Color.blue(value) * .114;
                    sample.setTextColor(luma > 155 ? Color.BLACK : Color.WHITE);
                }
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        showDialog(dialog);
    }

    private static Integer parseColor(String value) {
        String hex = value.trim();
        if (hex.startsWith("#")) hex = hex.substring(1);
        if (!hex.matches("[0-9a-fA-F]{6}")) return null;
        try { return Color.parseColor("#" + hex); } catch (IllegalArgumentException ignored) { return null; }
    }

    private void switchDesign(View origin) {
        if (changingDesign || getParentActivity() == null) return;
        final boolean target = !RebekkaAppearance.isMaterial3();
        final ViewGroup decor = (ViewGroup) getParentActivity().getWindow().getDecorView();
        if (!RebekkaAppearance.isAnimationEnabled() || !animationsAllowed() || decor.getWidth() == 0) {
            RebekkaAppearance.setMaterial3(target);
            refreshAppearance();
            return;
        }
        changingDesign = true;
        final int[] originLocation = new int[2], decorLocation = new int[2];
        origin.getLocationOnScreen(originLocation);
        decor.getLocationOnScreen(decorLocation);
        final float cx = originLocation[0] - decorLocation[0] + origin.getWidth() * .5f;
        final float cy = originLocation[1] - decorLocation[1] + origin.getHeight() * .5f;
        final CircleCover cover = new CircleCover(viewContext, cx, cy);
        cover.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        cover.setClickable(true);
        decor.addView(cover, new ViewGroup.LayoutParams(-1, -1));
        final float farX = Math.max(cx, decor.getWidth() - cx), farY = Math.max(cy, decor.getHeight() - cy);
        final float radius = (float) Math.hypot(farX, farY) + dp(4);
        ValueAnimator reveal = ValueAnimator.ofFloat(0f, radius);
        reveal.setDuration(460);
        reveal.setInterpolator(CubicBezierInterpolator.EASE_BOTH);
        reveal.addUpdateListener(animation -> { cover.radius = (float) animation.getAnimatedValue(); cover.invalidate(); });
        reveal.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                try {
                    RebekkaAppearance.setMaterial3(target);
                    refreshAppearance();
                } catch (Exception e) {
                    FileLog.e(e);
                }
                cover.postDelayed(() -> cover.animate().alpha(0f).setDuration(300).withEndAction(() -> {
                    decor.removeView(cover);
                    changingDesign = false;
                }).start(), 70);
            }
        });
        reveal.start();
    }

    private boolean animationsAllowed() {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) return false;
            return Settings.Global.getFloat(viewContext.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0;
        } catch (Exception ignored) { return true; }
    }

    private void refreshAppearance() {
        if (getParentActivity() instanceof LaunchActivity) {
            ((LaunchActivity) getParentActivity()).rebuildRebekkaAppearance();
        } else {
            RebekkaAppearance.refresh();
            if (getParentLayout() != null) getParentLayout().rebuildAllFragmentViews(true, true);
            else if (content != null) fillContent();
        }
    }

    private String themeName() {
        int mode = RebekkaAppearance.getThemeMode();
        if (mode == 0 && Theme.selectedAutoNightType != Theme.AUTO_NIGHT_TYPE_SYSTEM) {
            return tr("Автоматически · настройки Telegram", "Automatic · Telegram settings");
        }
        return mode == 1 ? tr("Светлая", "Light") : mode == 2 ? tr("Тёмная", "Dark") : tr("Как на устройстве", "Follow system");
    }

    private String fontName() {
        switch (RebekkaAppearance.getFont()) {
            case "roboto": return "Material 3 · Roboto";
            case "system": return tr("Системный", "System");
            case "custom": return RebekkaAppearance.getCustomFontName();
            default: return "Unbounded";
        }
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(viewContext);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(shape(color(Theme.key_windowBackgroundWhite), RebekkaAppearance.isMaterial3() ? 24 : 0));
        content.addView(card, LayoutHelper.createLinear(-1, -2));
        return card;
    }

    private void section(String title) {
        TextView label = text(title, 13, color(Theme.key_windowBackgroundWhiteBlueHeader), true);
        label.setTag(title);
        content.addView(label, LayoutHelper.createLinear(-1, -2, 16, 24, 16, 10));
    }

    private void note(String title) {
        TextView label = text(title, 12, color(Theme.key_windowBackgroundWhiteGrayText), false);
        label.setLineSpacing(dp(2), 1f);
        content.addView(label, LayoutHelper.createLinear(-1, -2, 14, 12, 14, 0));
    }

    private LinearLayout row(String title, String description, String value, View accessory) {
        LinearLayout row = new LinearLayout(viewContext);
        row.setTag(title);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(72));
        row.setPadding(dp(16), dp(14), dp(16), dp(14));
        row.setBackground(Theme.createSelectorDrawable(color(Theme.key_listSelector), 2));
        LinearLayout copy = new LinearLayout(viewContext);
        copy.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(title, 15, color(Theme.key_windowBackgroundWhiteBlackText), false);
        copy.addView(name, LayoutHelper.createLinear(-1, -2));
        if (description != null && !description.isEmpty()) {
            TextView detail = text(description, 11, color(Theme.key_windowBackgroundWhiteGrayText), false);
            detail.setLineSpacing(dp(2), 1f);
            copy.addView(detail, LayoutHelper.createLinear(-1, -2, 0, 5, 0, 0));
        }
        row.addView(copy, LayoutHelper.createLinear(0, -2, 1f));
        if (accessory != null) row.addView(accessory, LayoutHelper.createLinear(42, 32, 12, 0, 0, 0));
        else if (value != null) {
            TextView trailing = text(value, 20, color(Theme.key_windowBackgroundWhiteBlueText), false);
            trailing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(trailing, LayoutHelper.createLinear(-2, -2, 12, 0, 0, 0));
        }
        return row;
    }

    private void addRow(LinearLayout card, String title, String detail, Runnable action) {
        LinearLayout row = row(title, detail, "›", null);
        if (action != null) row.setOnClickListener(v -> action.run());
        card.addView(row, LayoutHelper.createLinear(-1, -2));
    }

    private void addSwitch(LinearLayout card, String title, String detail, boolean checked, Runnable action) {
        Switch toggle = new Switch(viewContext);
        toggle.setColors(Theme.key_switchTrack, Theme.key_switchTrackChecked, Theme.key_windowBackgroundWhite, Theme.key_windowBackgroundWhite);
        toggle.setChecked(checked, false);
        toggle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout row = row(title, detail, null, toggle);
        row.setOnClickListener(v -> action.run());
        row.setContentDescription(title + ". " + detail);
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Switch");
                info.setCheckable(true);
                info.setChecked(checked);
            }
        });
        card.addView(row, LayoutHelper.createLinear(-1, -2));
    }

    private void divider(LinearLayout parent) {
        View line = new View(viewContext);
        line.setBackgroundColor(color(Theme.key_divider));
        LinearLayout.LayoutParams lp = LayoutHelper.createLinear(-1, 1, 16, 0, 16, 0);
        lp.height = 1;
        parent.addView(line, lp);
    }

    private TextView text(String value, float size, int color, boolean medium) {
        TextView view = new TextView(viewContext);
        view.setText(value);
        view.setTextColor(color);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        view.setTypeface(RebekkaAppearance.getTypefaceForStyle(medium ? Typeface.BOLD : Typeface.NORMAL));
        view.setGravity(Gravity.START);
        return view;
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private int color(int key) { return Theme.getColor(key); }
    private static int dp(float value) { return AndroidUtilities.dp(value); }
    private void toast(String message) {
        if (getParentActivity() != null) Toast.makeText(getParentActivity(), message, Toast.LENGTH_LONG).show();
    }

    private static class CircleCover extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float cx, cy;
        float radius;
        CircleCover(Context context, float cx, float cy) {
            super(context);
            this.cx = cx;
            this.cy = cy;
            paint.setColor(Color.BLACK);
        }
        @Override protected void onDraw(Canvas canvas) { canvas.drawCircle(cx, cy, radius, paint); }
    }
}
