package org.telegram.ui.Components;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.browser.Browser;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.CameraScanActivity;

/** A permission-owning native scanner. A scanned link is never opened without confirmation. */
public final class RebekkaDrawerQrActivity extends BaseFragment {
    private static final int CAMERA_REQUEST = 9031;

    @Override public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle(LocaleController.getString(R.string.ScanQrCode));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) { if (id == -1) finishFragment(); }
        });
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(24), AndroidUtilities.dp(24), AndroidUtilities.dp(24));
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        TextView description = new TextView(context);
        description.setText(tr("Сканирование штатной камерой Telegram. Ссылка открывается только после подтверждения.", "Scan with Telegram's native camera. A link opens only after confirmation."));
        description.setTextSize(16);
        description.setGravity(Gravity.CENTER);
        description.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        root.addView(description, LayoutHelper.createLinear(-1, -2, 0, 0, 0, 24));
        TextView start = new TextView(context);
        start.setText(LocaleController.getString(R.string.ScanQrCode));
        start.setTextSize(17);
        start.setTypeface(AndroidUtilities.bold());
        start.setGravity(Gravity.CENTER);
        start.setTextColor(Theme.getColor(Theme.key_featuredStickers_buttonText));
        start.setBackground(Theme.createSimpleSelectorRoundRectDrawable(AndroidUtilities.dp(20),
                Theme.getColor(Theme.key_featuredStickers_addButton), Theme.getColor(Theme.key_featuredStickers_addButtonPressed)));
        start.setOnClickListener(v -> startScan());
        root.addView(start, LayoutHelper.createLinear(-1, 56));
        fragmentView = root;
        return root;
    }

    private void startScan() {
        if (getParentActivity() == null) return;
        if (Build.VERSION.SDK_INT >= 23 && getParentActivity().checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            getParentActivity().requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_REQUEST);
            return;
        }
        CameraScanActivity.showAsSheet(this, true, CameraScanActivity.TYPE_QR, new CameraScanActivity.CameraScanActivityDelegate() {
            @Override public void didFindQr(String value) {
                AndroidUtilities.runOnUIThread(() -> {
                    if (getParentActivity() == null || isFinished) return;
                    AlertDialog.Builder result = new AlertDialog.Builder(getParentActivity())
                            .setTitle(LocaleController.getString(R.string.ScanQrCode))
                            .setMessage(value).setNegativeButton(LocaleController.getString(R.string.Cancel), null);
                    // Unsupported schemes remain plain text, never arbitrary intents or login RPCs.
                    if (value != null && (value.startsWith("https://") || value.startsWith("http://") || value.startsWith("tg://"))) {
                        result.setPositiveButton(LocaleController.getString(R.string.Open), (dialog, which) -> Browser.openUrl(getParentActivity(), value));
                    }
                    showDialog(result.create());
                }, 250);
            }
        });
    }

    @Override public void onRequestPermissionsResultFragment(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResultFragment(requestCode, permissions, results);
        if (requestCode != CAMERA_REQUEST) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startScan();
        else if (getParentActivity() != null) showDialog(new AlertDialog.Builder(getParentActivity())
                .setMessage(LocaleController.getString(R.string.QRCodePermissionNoCameraWithHint))
                .setPositiveButton(LocaleController.getString(R.string.OK), null).create());
    }

    private static String tr(String ru, String en) {
        String language = LocaleController.getInstance().getCurrentLocale().getLanguage();
        return "ru".equals(language) || "uk".equals(language) || "be".equals(language) ? ru : en;
    }
}
