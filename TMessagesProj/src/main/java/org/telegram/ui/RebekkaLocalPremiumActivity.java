package org.telegram.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.RebekkaFeatures;
import org.telegram.messenger.RebekkaLocalPremium;
import org.telegram.messenger.RebekkaSharedProfiles;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_stars;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

/** Local visual controls, separate from the real Telegram Premium subscription. */
public final class RebekkaLocalPremiumActivity extends BaseFragment {
    private final long expectedOwner = UserConfig.getInstance(currentAccount).getClientUserId();
    private LinearLayout content;
    private SelectAnimatedEmojiDialog.SelectAnimatedEmojiDialogWindow statusWindow;

    private static String tr(String ru, String en) {
        String language = LocaleController.getInstance().getCurrentLocale().getLanguage();
        return "ru".equals(language) || "uk".equals(language) || "be".equals(language) ? ru : en;
    }

    @Override public View createView(Context context) {
        actionBar.setBackButtonImage(org.telegram.messenger.R.drawable.ic_ab_back);
        actionBar.setTitle(tr("Локальный Premium", "Local Premium"));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) { if (id == -1) finishFragment(); }
        });
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray, getResourceProvider()));
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, AndroidUtilities.dp(14), 0, AndroidUtilities.dp(28));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        fragmentView = scroll;
        fill();
        return fragmentView;
    }

    @Override public void onResume() { super.onResume(); if (content != null) fill(); }

    private void fill() {
        content.removeAllViews();
        note(RebekkaFeatures.localPremium()
                ? tr("Включён · статус и цвета видны пользователям Rebekka. Подписка Telegram Premium не меняется.",
                     "Enabled · status and colors are visible in Rebekka. Telegram Premium subscription is unchanged.")
                : tr("Выключен · включить можно в «Настройках Rebekka» под «Режимом призрака».",
                     "Disabled · enable in Rebekka settings below Ghost mode."));
        TLRPC.User self = getUserConfig().getCurrentUser();
        Long status = UserObject.getEmojiStatusDocumentId(self);
        row(tr("Статус эмодзи", "Emoji status"), status == null ? tr("Не выбран", "Not selected") : tr("Выбран · изменить", "Selected · change"), this::statusPicker);
        row(tr("Цвет имени и узор сообщений", "Name color and message pattern"), tr("Штатная палитра Rebekka", "Native Rebekka palette"), () -> {
            if (canEdit()) presentFragment(new PeerColorActivity(0));
        });
        row(tr("Вернуть статус Telegram", "Restore Telegram status"), tr("Удалить только локальную замену статуса", "Remove only the local status override"), () -> {
            if (canEdit()) { RebekkaLocalPremium.clear(currentAccount, true); fill(); }
        });
        row(tr("Сбросить локальный Premium", "Reset local Premium"), tr("Вернуть статус и цвета Telegram", "Restore Telegram status and colors"), () -> {
            if (!canEdit()) return;
            showDialog(new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                    .setTitle(tr("Сбросить локальный Premium?", "Reset local Premium?"))
                    .setMessage(tr("Настройки этого аккаунта сбросятся. Изменение автоматически увидят другие пользователи Rebekka.", "This account's settings will reset. Other Rebekka users will see the change automatically."))
                    .setPositiveButton(tr("Сбросить", "Reset"), (d, w) -> { RebekkaLocalPremium.clear(currentAccount, false); fill(); })
                    .setNegativeButton(tr("Отмена", "Cancel"), null).create());
        });
    }

    private boolean canEdit() {
        if (getUserConfig().getClientUserId() != expectedOwner || !getUserConfig().isClientActivated()) {
            finishFragment(); return false;
        }
        if (!RebekkaFeatures.localPremium()) {
            Toast.makeText(getContext(), tr("Включи «Локальный Premium» под «Режимом призрака» в «Настройках Rebekka»", "Enable Local Premium below Ghost mode in Rebekka settings"), Toast.LENGTH_SHORT).show();
            return false;
        }
        return true;
    }

    private void statusPicker() {
        if (!canEdit() || statusWindow != null || UserConfig.selectedAccount != currentAccount) return;
        SelectAnimatedEmojiDialog.preload(currentAccount);
        SelectAnimatedEmojiDialog picker = new SelectAnimatedEmojiDialog(this, getContext(), true, null,
                SelectAnimatedEmojiDialog.TYPE_EMOJI_STATUS, getResourceProvider()) {
            @Override protected void onEmojiSelected(View view, Long documentId, TLRPC.Document document,
                                                      TL_stars.TL_starGiftUnique gift, Integer until) {
                // Only artwork is local; collectible ownership is deliberately not impersonated.
                if (canEdit()) RebekkaLocalPremium.setStatus(currentAccount, expectedOwner,
                        documentId == null ? 0 : documentId, until == null ? 0 : until);
                if (statusWindow != null) statusWindow.dismiss();
                fill();
            }
        };
        picker.setSelected(UserObject.getEmojiStatusDocumentId(getUserConfig().getCurrentUser()));
        statusWindow = new SelectAnimatedEmojiDialog.SelectAnimatedEmojiDialogWindow(picker, LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT) {
            @Override public void dismiss() { super.dismiss(); statusWindow = null; }
        };
        statusWindow.showAtLocation(fragmentView, Gravity.CENTER, 0, 0);
        // Unlike showAsDropDown(), the native window's showAtLocation() does
        // not dispatch onShow(). The picker starts with scaleX/scaleY = 0:
        // omitting this lifecycle leaves an invisible popup over a dimmed app.
        picker.onShow(statusWindow::dismiss);
        statusWindow.dimBehind();
    }

    private void row(String title, String detail, Runnable action) {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(13), AndroidUtilities.dp(20), AndroidUtilities.dp(13));
        row.setBackground(Theme.getSelectorDrawable(false));
        row.addView(text(title, 16, Theme.key_windowBackgroundWhiteBlackText), LayoutHelper.createLinear(-1, -2));
        row.addView(text(detail, 13, Theme.key_windowBackgroundWhiteGrayText), LayoutHelper.createLinear(-1, -2, 0, 5, 0, 0));
        row.setOnClickListener(v -> action.run());
        content.addView(row, LayoutHelper.createLinear(-1, -2));
    }

    private void note(String value) {
        TextView text = text(value, 13, Theme.key_windowBackgroundWhiteGrayText);
        text.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(12), AndroidUtilities.dp(20), AndroidUtilities.dp(18));
        content.addView(text, LayoutHelper.createLinear(-1, -2));
    }

    private TextView text(String value, int size, int colorKey) {
        TextView text = new TextView(getContext());
        text.setText(value); text.setTextSize(size);
        text.setTextColor(Theme.getColor(colorKey, getResourceProvider()));
        text.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        return text;
    }

    @Override public void onFragmentDestroy() {
        if (statusWindow != null) statusWindow.dismiss();
        super.onFragmentDestroy();
    }
}
