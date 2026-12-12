/*
 * Rebekka classic menu, GPL-2.0-or-later. Layout lineage: Telegram/AyuGram public
 * DrawerProfileCell, DrawerUserCell and DrawerLayoutAdapter (see implementation report).
 * Current Telegram account/navigation APIs are used; no old transport engine is imported.
 */
package org.telegram.ui.Components;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.PorterDuff;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import org.telegram.PhoneFormat.PhoneFormat;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.RebekkaAppearance;
import org.telegram.messenger.RebekkaCustomization;
import org.telegram.messenger.RebekkaFeatures;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.browser.Browser;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.CallLogActivity;
import org.telegram.ui.ChannelCreateActivity;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.ContactsActivity;
import org.telegram.ui.DialogsActivity;
import org.telegram.ui.GroupCreateActivity;
import org.telegram.ui.LaunchActivity;
import org.telegram.ui.LoginActivity;
import org.telegram.ui.ProfileActivity;
import org.telegram.ui.RebekkaSettingsActivity;
import org.telegram.ui.SettingsActivity;
import org.telegram.ui.web.BookmarksFragment;

import java.util.ArrayList;
import java.util.Comparator;

/** Persistent classic side-panel content with native account switching and real actions. */
public final class RebekkaClassicDrawerView extends FrameLayout {
    private final LaunchActivity activity;
    private final RebekkaClassicDrawerContainer container;
    private final LinearLayout content;
    private boolean accountsShown;
    private int topInset = AndroidUtilities.statusBarHeight, bottomInset;
    private SnowflakesEffect snow;

    public RebekkaClassicDrawerView(LaunchActivity activity, RebekkaClassicDrawerContainer container) {
        super(activity);
        this.activity = activity;
        this.container = container;
        accountsShown = ApplicationLoader.applicationContext.getSharedPreferences("rebekka_classic_drawer", Context.MODE_PRIVATE)
                .getBoolean("accountsShown", UserConfig.getActivatedAccountsCount() > 1);
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        ViewCompat.setOnApplyWindowInsetsListener(this, (view, insets) -> {
            Insets system = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            if (topInset != system.top || bottomInset != system.bottom) {
                topInset = system.top; bottomInset = system.bottom; refresh();
            }
            return WindowInsetsCompat.CONSUMED;
        });
        refresh();
    }

    public void refresh() {
        content.removeAllViews();
        snow = null;
        setBackgroundColor(Theme.getColor(Theme.key_chats_menuBackground));
        content.setPadding(0, 0, 0, bottomInset);
        int account = UserConfig.selectedAccount;
        TLRPC.User user = UserConfig.getInstance(account).getCurrentUser();
        boolean signedIn = user != null && UserConfig.getInstance(account).isClientActivated();
        FrameLayout header = new FrameLayout(activity);
        header.setBackgroundColor(Theme.getColor(Theme.key_chats_menuTopBackground));
        content.addView(header, new LinearLayout.LayoutParams(-1, dp(148) + topInset));
        BackupImageView avatar = new BackupImageView(activity);
        AvatarDrawable placeholder = user == null ? new AvatarDrawable() : new AvatarDrawable(user);
        float radius = RebekkaCustomization.avatarRadius(dp(32), false, dp(32));
        avatar.setRoundRadius((int) radius); placeholder.setRoundRadius((int) radius);
        avatar.getImageReceiver().setCurrentAccount(account);
        if (user != null) avatar.setForUserOrChat(user, placeholder); else avatar.setImageDrawable(placeholder);
        header.addView(avatar, LayoutHelper.createFrame(64, 64, Gravity.LEFT | Gravity.TOP, 16, topInset / AndroidUtilities.density + 11, 0, 0));
        if (signedIn) avatar.setOnClickListener(v -> profile(user.id));
        TextView name = text(signedIn ? UserObject.getUserName(user) : "Rebekka", 15, true, Theme.key_chats_menuName);
        org.telegram.messenger.RebekkaBadges.bind(name, signedIn ? user.id : 0, name.getText());
        RebekkaBadgeTouch.bind(name);
        name.setSingleLine(); name.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(name, LayoutHelper.createFrame(-1, 24, Gravity.LEFT | Gravity.BOTTOM, 16, 0, 54, 29));
        String phone = signedIn && !RebekkaFeatures.hidePhone() && !TextUtils.isEmpty(user.phone)
                ? PhoneFormat.getInstance().format("+" + user.phone)
                : signedIn && !TextUtils.isEmpty(user.username) ? "@" + user.username : "Rebekka";
        TextView number = text(phone, 13, false, Theme.key_chats_menuPhone);
        number.setSingleLine(); number.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(number, LayoutHelper.createFrame(-1, 22, Gravity.LEFT | Gravity.BOTTOM, 16, 0, 54, 8));
        ImageView expand = icon(R.drawable.msg_expand, Theme.key_chats_menuName);
        expand.setRotation(accountsShown ? 180 : 0);
        expand.setContentDescription(tr("Аккаунты", "Accounts"));
        header.addView(expand, LayoutHelper.createFrame(48, 54, Gravity.RIGHT | Gravity.BOTTOM));
        View.OnClickListener toggleAccounts = v -> {
            accountsShown = !accountsShown;
            ApplicationLoader.applicationContext.getSharedPreferences("rebekka_classic_drawer", Context.MODE_PRIVATE)
                    .edit().putBoolean("accountsShown", accountsShown).apply();
            refresh();
        };
        expand.setOnClickListener(toggleAccounts); name.setOnClickListener(toggleAccounts); number.setOnClickListener(toggleAccounts);
        ImageView night = icon(R.drawable.menu_night_mode_24, Theme.key_chats_menuName);
        night.setContentDescription(tr("Сменить тему", "Switch theme"));
        header.addView(night, LayoutHelper.createFrame(48, 48, Gravity.RIGHT | Gravity.TOP, 0, topInset / AndroidUtilities.density + 4, 4, 0));
        night.setOnClickListener(v -> container.closeDrawerThen(() -> {
            RebekkaAppearance.setThemeMode(RebekkaAppearance.isDark() ? 1 : 2);
            activity.rebuildRebekkaAppearance();
        }));

        if (accountsShown) {
            ArrayList<Integer> accounts = new ArrayList<>();
            for (int a : org.telegram.messenger.RebekkaAccountRegistry.iterationSlots()) if (UserConfig.getInstance(a).isClientActivated()) accounts.add(a);
            accounts.sort(Comparator.comparingInt(a -> UserConfig.getInstance(a).loginTime));
            for (int a : accounts) addAccount(a);
            int max = Math.min(UserConfig.MAX_ACCOUNT_COUNT, UserConfig.getMaxAccountCount());
            if (org.telegram.messenger.RebekkaAccountRegistry.isDynamicEnabled()) {
                addAction(LocaleController.getString(R.string.AddAccount), R.drawable.msg_contacts, () -> {
                    container.closeDrawerThen(() -> org.telegram.messenger.RebekkaAccountRegistry.startLogin(
                            slot -> activity.presentFragment(new LoginActivity(slot), false, false)));
                });
            } else if (accounts.size() < max) {
                int available = -1;
                for (int a : org.telegram.messenger.RebekkaAccountRegistry.slots()) if (!UserConfig.getInstance(a).isClientActivated()) { available = a; break; }
                final int freeAccount = available;
                if (freeAccount >= 0) addAction(LocaleController.getString(R.string.AddAccount), R.drawable.msg_contacts,
                        () -> open(new LoginActivity(freeAccount)));
            }
            divider();
        }
        spacer(8);
        if (signedIn) {
            visible(RebekkaCustomization.MENU_PROFILE, tr("Мой профиль", "My profile"), R.drawable.msg_contacts, () -> profile(user.id));
            visible(RebekkaCustomization.MENU_STATUS, tr("Сменить статус", "Change status"), R.drawable.msg_settings_old,
                    () -> container.closeDrawerThen(() -> {
                        DialogsActivity source = activity.getRebekkaDialogsForDrawer();
                        if (source != null) source.showSelectStatusDialog();
                    }));
            visible(RebekkaCustomization.MENU_ARCHIVE, tr("Архив чатов", "Archived chats"), R.drawable.msg_archive, () -> {
                Bundle args = new Bundle(); args.putInt("folderId", 1); open(new DialogsActivity(args));
            });
            visible(RebekkaCustomization.MENU_GROUP, LocaleController.getString(R.string.NewGroup), R.drawable.outline_groups_24, () -> open(new GroupCreateActivity(new Bundle())));
            visible(RebekkaCustomization.MENU_SECRET, LocaleController.getString(R.string.NewSecretChat), R.drawable.msg_secret, () -> {
                Bundle args = new Bundle(); args.putBoolean("createSecretChat", true); open(new ContactsActivity(args));
            });
            visible(RebekkaCustomization.MENU_CHANNEL, LocaleController.getString(R.string.NewChannel), R.drawable.msg_channel, () -> {
                Bundle args = new Bundle(); args.putInt("step", 0); open(new ChannelCreateActivity(args));
            });
            visible(RebekkaCustomization.MENU_CONTACTS, LocaleController.getString(R.string.Contacts), R.drawable.msg_contacts, () -> open(new ContactsActivity(new Bundle())));
            visible(RebekkaCustomization.MENU_CALLS, LocaleController.getString(R.string.Calls), R.drawable.msg_calls, () -> open(new CallLogActivity(new Bundle())));
            visible(RebekkaCustomization.MENU_SAVED, LocaleController.getString(R.string.SavedMessages), R.drawable.outline_saved_24, () -> {
                Bundle args = new Bundle(); args.putLong("user_id", user.id); open(new ChatActivity(args));
            });
            visible(RebekkaCustomization.MENU_SETTINGS, LocaleController.getString(R.string.Settings), R.drawable.msg_settings_old, () -> open(new SettingsActivity()));
            visible(RebekkaCustomization.MENU_BROWSER, tr("Браузер: закладки", "Browser: bookmarks"), R.drawable.msg_archive,
                    () -> open(new BookmarksFragment(null, url -> Browser.openUrl(activity, url))));
            visible(RebekkaCustomization.MENU_QR, LocaleController.getString(R.string.ScanQrCode), R.drawable.msg_qrcode, () -> open(new RebekkaDrawerQrActivity()));
        }
        divider();
        addAction(RebekkaSettingsActivity.localizedTitle(), R.drawable.settings_chat, () -> open(new RebekkaSettingsActivity()));
        content.addView(RebekkaMenuDialog.createBypassCell(activity, null, () -> {
            DialogsActivity source = activity.getRebekkaDialogsForDrawer();
            if (source != null) source.refreshRebekkaDrawerProxy();
        }), LayoutHelper.createLinear(-1, -2));
        visible(RebekkaCustomization.MENU_EXIT, tr("Закрыть приложение", "Close app"), R.drawable.msg_close, () -> {
            container.closeDrawerThen(() -> new AlertDialog.Builder(activity)
                    .setTitle(tr("Закрыть Rebekka?", "Close Rebekka?"))
                    .setMessage(tr("Аккаунты и фоновые уведомления сохранятся. Это не выход из аккаунта.", "Accounts and background notifications are retained. This is not a logout."))
                    .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                    .setPositiveButton(tr("Закрыть", "Close"), (dialog, which) -> activity.finishAndRemoveTask()).show());
        });
        spacer(12);
        TextView brand = text("Rebekka", 12, false, Theme.key_windowBackgroundWhiteGrayText);
        brand.setPadding(dp(16), dp(10), dp(16), dp(10));
        content.addView(brand, LayoutHelper.createLinear(-1, -2));
        invalidate();
    }

    private void addAccount(int account) {
        TLRPC.User user = UserConfig.getInstance(account).getCurrentUser();
        if (user == null) return;
        FrameLayout row = new FrameLayout(activity);
        row.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector)));
        BackupImageView avatar = new BackupImageView(activity);
        AvatarDrawable placeholder = new AvatarDrawable(user);
        float radius = RebekkaCustomization.avatarRadius(dp(18), false, dp(18));
        avatar.setRoundRadius((int) radius); placeholder.setRoundRadius((int) radius);
        avatar.getImageReceiver().setCurrentAccount(account);
        avatar.setForUserOrChat(user, placeholder);
        row.addView(avatar, LayoutHelper.createFrame(36, 36, Gravity.LEFT | Gravity.TOP, 14, 6, 0, 0));
        TextView name = text(UserObject.getUserName(user), 15, true, Theme.key_chats_menuItemText);
        org.telegram.messenger.RebekkaBadges.bind(name, user.id, name.getText());
        RebekkaBadgeTouch.bind(name);
        name.setSingleLine(); name.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(name, LayoutHelper.createFrame(-1, 48, Gravity.LEFT | Gravity.TOP, 72, 0, 20, 0));
        boolean selected = account == UserConfig.selectedAccount;
        if (selected) {
            GroupCreateCheckBox check = new GroupCreateCheckBox(activity);
            check.setChecked(true, false); check.setCheckScale(.9f);
            check.setColorKeysOverrides(Theme.key_chats_unreadCounterText, Theme.key_chats_unreadCounter, Theme.key_chats_menuBackground);
            row.addView(check, LayoutHelper.createFrame(18, 18, Gravity.LEFT | Gravity.TOP, 37, 27, 0, 0));
        }
        row.setContentDescription(UserObject.getUserName(user) + (selected ? tr(", выбран", ", selected") : ""));
        row.setOnClickListener(v -> container.closeDrawerThen(() -> {
            if (UserConfig.isValidAccount(account) && account != UserConfig.selectedAccount) activity.switchToAccount(account, true);
        }));
        content.addView(row, LayoutHelper.createLinear(-1, 48));
    }

    private void profile(long userId) { Bundle args = new Bundle(); args.putLong("user_id", userId); open(new ProfileActivity(args)); }
    private void open(BaseFragment fragment) { container.closeDrawerThen(() -> activity.presentFragment(fragment)); }
    private void visible(int id, String name, int icon, Runnable action) { if (RebekkaCustomization.menuItemVisible(id)) addAction(name, icon, action); }
    private void addAction(String name, int icon, Runnable action) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector)));
        ImageView image = icon(icon, Theme.key_chats_menuItemIcon);
        row.addView(image, LayoutHelper.createLinear(56, 48));
        TextView title = text(name, 15, true, Theme.key_chats_menuItemText);
        title.setSingleLine(); title.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(title, LayoutHelper.createLinear(0, -1, 1f, 0, 0, 16, 0));
        row.setOnClickListener(v -> action.run());
        content.addView(row, LayoutHelper.createLinear(-1, 48));
    }
    private void divider() {
        View line = new View(activity); line.setBackgroundColor(Theme.getColor(Theme.key_divider));
        content.addView(line, new LinearLayout.LayoutParams(-1, 1)); spacer(8);
    }
    private void spacer(int height) { content.addView(new View(activity), LayoutHelper.createLinear(-1, height)); }
    private ImageView icon(int resource, int colorKey) {
        ImageView icon = new ImageView(activity); icon.setImageResource(resource);
        icon.setScaleType(ImageView.ScaleType.CENTER); icon.setColorFilter(Theme.getColor(colorKey), PorterDuff.Mode.SRC_IN); return icon;
    }
    private TextView text(String value, int size, boolean bold, int colorKey) {
        TextView text = new TextView(activity); text.setText(value); text.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
        text.setTextColor(Theme.getColor(colorKey)); text.setGravity(Gravity.CENTER_VERTICAL);
        text.setTypeface(RebekkaAppearance.getTypefaceForStyle(bold ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL)); return text;
    }
    private static int dp(float value) { return AndroidUtilities.dp(value); }
    private static String tr(String ru, String en) {
        String language = LocaleController.getInstance().getCurrentLocale().getLanguage();
        return "ru".equals(language) || "uk".equals(language) || "be".equals(language) ? ru : en;
    }
    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (RebekkaCustomization.drawerSnow() && container.isDrawerVisible() && isAttachedToWindow() && hasWindowFocus()
                && RebekkaAppearance.isAnimationEnabled() && (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())) {
            if (snow == null) { snow = new SnowflakesEffect(1); snow.setForcedColor(Theme.getColor(Theme.key_chats_menuItemIcon)); }
            snow.onDraw(this, canvas);
        } else snow = null;
    }
}
