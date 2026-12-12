/* Rebekka is an unofficial Telegram client. GNU GPL v2 or later, like upstream. */
package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.app.Dialog;
import android.app.Activity;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.RebekkaProxyBootstrap;
import org.telegram.messenger.RebekkaAppearance;
import org.telegram.messenger.RebekkaCustomization;
import org.telegram.messenger.browser.Browser;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.LocaleController;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.LaunchActivity;
import org.telegram.ui.RebekkaSettingsActivity;
import org.telegram.ui.SettingsActivity;
import org.telegram.ui.ContactsActivity;
import org.telegram.ui.CallLogActivity;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.GroupCreateActivity;
import org.telegram.ui.ProfileActivity;
import org.telegram.ui.DialogsActivity;
import org.telegram.ui.ChannelCreateActivity;
import org.telegram.ui.web.BookmarksFragment;

/** Rebekka's side menu, independent of Telegram's external-proxy settings. */
public final class RebekkaMenuDialog extends Dialog {
    private final Theme.ResourcesProvider resourcesProvider;
    private final FrameLayout panel;
    private final Activity ownerActivity;

    public RebekkaMenuDialog(Context context, Theme.ResourcesProvider resourcesProvider, Runnable onChanged) {
        this(context, resourcesProvider, onChanged, null);
    }

    public RebekkaMenuDialog(Context context, Theme.ResourcesProvider resourcesProvider, Runnable onChanged, BaseFragment source) {
        super(context, R.style.TransparentDialog);
        this.resourcesProvider = resourcesProvider;
        ownerActivity = context instanceof Activity ? (Activity) context : LaunchActivity.instance;
        setCancelable(true);
        setCanceledOnTouchOutside(true);
        panel = new FrameLayout(context) {
            private SnowflakesEffect snow;
            @Override protected void dispatchDraw(Canvas canvas) {
                super.dispatchDraw(canvas);
                if (RebekkaCustomization.drawerSnow() && RebekkaMenuDialog.this.isShowing()
                        && isAttachedToWindow() && hasWindowFocus() && RebekkaAppearance.isAnimationEnabled()
                        && (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())) {
                    if (snow == null) {
                        snow = new SnowflakesEffect(1);
                        snow.setForcedColor(color(Theme.key_windowBackgroundWhiteGrayIcon));
                    }
                    snow.onDraw(this, canvas);
                } else {
                    snow = null;
                }
            }
        };
        panel.setBackgroundColor(color(Theme.key_windowBackgroundWhite));
        if (Build.VERSION.SDK_INT >= 29) panel.setForceDarkAllowed(false);
        ViewCompat.setOnApplyWindowInsetsListener(panel, (view, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        panel.addView(scroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout header = new FrameLayout(context);
        final int account = UserConfig.selectedAccount;
        final TLRPC.User user = UserConfig.getInstance(account).getCurrentUser();
        final boolean signedIn = user != null && UserConfig.getInstance(account).isClientActivated();
        header.setBackgroundColor(color(Theme.key_actionBarDefault));
        content.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, signedIn ? 176 : 112));
        TextView title = new TextView(context);
        title.setText(signedIn ? UserObject.getUserName(user) : "Rebekka");
        title.setSingleLine();
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, signedIn ? 16 : 24);
        title.setTypeface(AndroidUtilities.bold());
        title.setTextColor(color(Theme.key_actionBarDefaultTitle));
        title.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(title, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 40,
                Gravity.LEFT | Gravity.BOTTOM, 24, 0, 24, signedIn ? 28 : 20));
        if (signedIn) {
            BackupImageView avatar = new BackupImageView(context);
            avatar.setRoundRadius(dp(28));
            avatar.setForUserOrChat(user, new AvatarDrawable(user));
            avatar.setContentDescription(UserObject.getUserName(user));
            header.addView(avatar, LayoutHelper.createFrame(56, 56, Gravity.TOP | Gravity.LEFT, 24, 24, 0, 0));
            TextView subtitle = new TextView(context);
            subtitle.setText(user.username == null || user.username.isEmpty() ? "Rebekka" : "@" + user.username);
            subtitle.setTextSize(12);
            subtitle.setTextColor(color(Theme.key_actionBarDefaultSubtitle));
            header.addView(subtitle, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 24, Gravity.BOTTOM | Gravity.LEFT, 24, 0, 24, 10));
            header.setOnClickListener(v -> { Bundle args = new Bundle(); args.putLong("user_id", user.id); open(new ProfileActivity(args)); });
        }
        ImageView close = new ImageView(context);
        close.setImageResource(R.drawable.msg_close);
        close.setScaleType(ImageView.ScaleType.CENTER);
        close.setColorFilter(color(Theme.key_actionBarDefaultTitle), PorterDuff.Mode.SRC_IN);
        close.setBackground(Theme.createSelectorDrawable(color(Theme.key_listSelector)));
        close.setContentDescription("Закрыть меню");
        close.setOnClickListener(v -> dismiss());
        header.addView(close, LayoutHelper.createFrame(48, 48, Gravity.RIGHT | Gravity.TOP, 0, 8, 8, 0));
        View divider = new View(context);
        divider.setBackgroundColor(color(Theme.key_divider));
        content.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        if (signedIn) {
            addVisibleItem(content, RebekkaCustomization.MENU_PROFILE, tr("Мой профиль", "My profile"), R.drawable.msg_contacts, () -> {
                Bundle args = new Bundle(); args.putLong("user_id", user.id); open(new ProfileActivity(args));
            });
            if (source instanceof DialogsActivity) {
                addVisibleItem(content, RebekkaCustomization.MENU_STATUS, tr("Сменить статус", "Change status"), R.drawable.msg_settings_old, () -> {
                    dismiss(); ((DialogsActivity) source).showSelectStatusDialog();
                });
            }
            addVisibleItem(content, RebekkaCustomization.MENU_ARCHIVE, tr("Архив чатов", "Archived chats"), R.drawable.msg_archive, () -> {
                Bundle args = new Bundle(); args.putInt("folderId", 1); open(new DialogsActivity(args));
            });
            addVisibleItem(content, RebekkaCustomization.MENU_GROUP, LocaleController.getString(R.string.NewGroup), R.drawable.outline_groups_24, () -> open(new GroupCreateActivity(new Bundle())));
            addVisibleItem(content, RebekkaCustomization.MENU_SECRET, LocaleController.getString(R.string.NewSecretChat), R.drawable.msg_secret, () -> {
                Bundle args = new Bundle(); args.putBoolean("createSecretChat", true); open(new ContactsActivity(args));
            });
            addVisibleItem(content, RebekkaCustomization.MENU_CHANNEL, LocaleController.getString(R.string.NewChannel), R.drawable.msg_channel, () -> {
                Bundle args = new Bundle(); args.putInt("step", 0); open(new ChannelCreateActivity(args));
            });
            addVisibleItem(content, RebekkaCustomization.MENU_CONTACTS, LocaleController.getString(R.string.Contacts), R.drawable.msg_contacts, () -> open(new ContactsActivity(new Bundle())));
            addVisibleItem(content, RebekkaCustomization.MENU_CALLS, LocaleController.getString(R.string.Calls), R.drawable.msg_calls, () -> open(new CallLogActivity(new Bundle())));
            addVisibleItem(content, RebekkaCustomization.MENU_SAVED, LocaleController.getString(R.string.SavedMessages), R.drawable.outline_saved_24, () -> {
                Bundle args = new Bundle(); args.putLong("user_id", user.id); open(new ChatActivity(args));
            });
            addVisibleItem(content, RebekkaCustomization.MENU_SETTINGS, LocaleController.getString(R.string.Settings), R.drawable.msg_settings_old, () -> open(new SettingsActivity()));
            addVisibleItem(content, RebekkaCustomization.MENU_BROWSER, tr("Браузер: закладки", "Browser: bookmarks"), R.drawable.msg_archive,
                    () -> open(new BookmarksFragment(null, url -> Browser.openUrl(ownerActivity, url))));
            addVisibleItem(content, RebekkaCustomization.MENU_QR, LocaleController.getString(R.string.ScanQrCode), R.drawable.msg_qrcode,
                    () -> open(new RebekkaDrawerQrActivity()));
        }
        content.addView(createBypassCell(context, resourcesProvider, onChanged),
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        if (context instanceof LaunchActivity) {
            TextCell settings = new TextCell(context, 18, false, false, resourcesProvider);
            settings.heightDp = 56;
            settings.setTextAndIcon(RebekkaSettingsActivity.localizedTitle(), R.drawable.settings_chat, false);
            settings.setColors(Theme.key_windowBackgroundWhiteGrayIcon, Theme.key_windowBackgroundWhiteBlackText);
            settings.setBackground(Theme.createSelectorDrawable(color(Theme.key_listSelector)));
            settings.setOnClickListener(v -> {
                dismiss();
                ((LaunchActivity) context).presentFragment(new RebekkaSettingsActivity());
            });
            content.addView(settings, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }
        TextCell night = new TextCell(context, 18, true, false, resourcesProvider);
        night.heightDp = 56;
        night.setTextAndCheckAndIcon("ru".equals(LocaleController.getInstance().getCurrentLocale().getLanguage()) ? "Ночной режим" : "Night mode", RebekkaAppearance.isDark(), R.drawable.menu_night_mode_24, false);
        night.setColors(Theme.key_windowBackgroundWhiteGrayIcon, Theme.key_windowBackgroundWhiteBlackText);
        night.setBackground(Theme.createSelectorDrawable(color(Theme.key_listSelector)));
        night.setOnClickListener(v -> {
            RebekkaAppearance.setThemeMode(RebekkaAppearance.isDark() ? 1 : 2);
            dismiss();
            if (LaunchActivity.instance != null) LaunchActivity.instance.rebuildRebekkaAppearance();
        });
        content.addView(night, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addVisibleItem(content, RebekkaCustomization.MENU_EXIT, tr("Закрыть приложение", "Close app"), R.drawable.msg_close, () -> {
            if (ownerActivity == null) return;
            new AlertDialog.Builder(ownerActivity, resourcesProvider)
                    .setTitle(tr("Закрыть Rebekka?", "Close Rebekka?"))
                    .setMessage(tr("Аккаунты сохранятся. Фоновые уведомления продолжат работать; это не выход из аккаунта.", "Your accounts stay signed in. Background notifications remain enabled; this is not a logout."))
                    .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                    .setPositiveButton(tr("Закрыть", "Close"), (dialog, which) -> {
                        dismiss();
                        ownerActivity.finishAndRemoveTask();
                    }).show();
        });
        TextView description = new TextView(context);
        description.setText(bypassDescription());
        description.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        description.setTextColor(color(Theme.key_windowBackgroundWhiteGrayText));
        description.setLineSpacing(dp(3), 1f);
        content.addView(description, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 4, 24, 24));
        setContentView(panel);
        RebekkaViewAppearance.attach(panel);
    }

    private void open(BaseFragment fragment) {
        dismiss();
        if (getContext() instanceof LaunchActivity) ((LaunchActivity) getContext()).presentFragment(fragment);
        else if (LaunchActivity.instance != null) LaunchActivity.instance.presentFragment(fragment);
    }

    private void addItem(LinearLayout content, String text, int icon, Runnable action) {
        TextCell cell = new TextCell(getContext(), 18, false, false, resourcesProvider);
        cell.heightDp = RebekkaAppearance.isMaterial3() ? 56 : 50;
        cell.setTextAndIcon(text, icon, false);
        cell.setColors(Theme.key_windowBackgroundWhiteGrayIcon, Theme.key_windowBackgroundWhiteBlackText);
        cell.setBackground(Theme.createSelectorDrawable(color(Theme.key_listSelector)));
        cell.setOnClickListener(v -> action.run());
        content.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private void addVisibleItem(LinearLayout content, int item, String text, int icon, Runnable action) {
        if (RebekkaCustomization.menuItemVisible(item)) addItem(content, text, icon, action);
    }

    private static String tr(String ru, String en) {
        String language = LocaleController.getInstance().getCurrentLocale().getLanguage();
        return "ru".equals(language) || "uk".equals(language) || "be".equals(language) ? ru : en;
    }

    public static String bypassDescription() {
        return tr("При подключении VPN встроенный обход временно отключается.",
                "The built-in bypass pauses automatically while a VPN is connected.");
    }

    /** The same visual switch can also be placed into the ordinary overflow menu. */
    public static TextCell createBypassCell(Context context, Theme.ResourcesProvider provider, Runnable onChanged) {
        TextCell cell = new TextCell(context, 18, true, true, provider);
        cell.heightDp = 52;
        cell.setTextAndCheckAndIcon("Обход", RebekkaProxyBootstrap.isEnabled(), R.drawable.outline_shield_check, false);
        cell.setColors(Theme.key_windowBackgroundWhiteGrayIcon, Theme.key_windowBackgroundWhiteBlackText);
        cell.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector, provider)));
        cell.getCheckBox().setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        cell.setOnClickListener(v -> {
            RebekkaProxyBootstrap.setEnabled(!RebekkaProxyBootstrap.isEnabled());
            cell.setChecked(RebekkaProxyBootstrap.isEnabled());
            if (onChanged != null) onChanged.run();
        });
        return cell;
    }

    private int color(int key) { return Theme.getColor(key, resourcesProvider); }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window window = getWindow();
        if (window == null) return;
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND
                | WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
        window.setDimAmount(0.35f);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setStatusBarColor(color(Theme.key_windowBackgroundWhite));
        window.setNavigationBarColor(color(Theme.key_windowBackgroundWhite));
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams attributes = window.getAttributes();
            attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(attributes);
        }
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, panel);
        boolean light = ColorUtils.calculateLuminance(color(Theme.key_windowBackgroundWhite)) > 0.7;
        controller.setAppearanceLightStatusBars(light);
        controller.setAppearanceLightNavigationBars(light);
    }

    @Override
    protected void onStart() {
        super.onStart();
        Window window = getWindow();
        if (window == null) return;
        DisplayMetrics metrics = new DisplayMetrics();
        window.getWindowManager().getDefaultDisplay().getMetrics(metrics);
        int width = Math.max(1, Math.min(dp(RebekkaAppearance.isMaterial3() ? 320 : 280), metrics.widthPixels - dp(32)));
        window.setGravity(Gravity.LEFT | Gravity.TOP);
        window.setLayout(width, ViewGroup.LayoutParams.MATCH_PARENT);
        ViewCompat.requestApplyInsets(panel);
    }
}
