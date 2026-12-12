package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.RebekkaCallDiagnostics;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;

/** Explicit, local-only viewing and copying of the bounded call-stage report. */
public final class RebekkaCallDiagnosticsDialog {
    private RebekkaCallDiagnosticsDialog() { }

    public static AlertDialog create(Context context) {
        return create(context, org.telegram.messenger.UserConfig.selectedAccount);
    }

    public static AlertDialog create(Context context, int account) {
        if (!available(account)) return null;
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), 0, dp(24), dp(8));

        TextView explanation = text(context, tr(
                "Этапы последнего звонка. Отчёт хранится на устройстве.",
                "Last-call stages. The report stays on this device."),
                14, Theme.key_dialogTextGray);
        explanation.setLineSpacing(dp(2), 1f);
        content.addView(explanation, LayoutHelper.createLinear(-1, -2, 0, 0, 0, 16));

        // AlertDialog supplies the scroll container and keeps its actions visible
        // when the retained report is longer than the available screen height.
        TextView report = text(context, RebekkaCallDiagnostics.report(account), 13, Theme.key_dialogTextBlack);
        report.setTypeface(Typeface.MONOSPACE);
        report.setLineSpacing(dp(3), 1f);
        report.setTextDirection(TextView.TEXT_DIRECTION_LTR);
        content.addView(report, LayoutHelper.createLinear(-1, -2));

        AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(tr("Диагностика звонков", "Call diagnostics"))
                .setView(content)
                .setPositiveButton(tr("Копировать", "Copy"), (whichDialog, which) -> {
                    if (!available(account)) { whichDialog.dismiss(); return; }
                    // Copy exactly the visible snapshot, only after an explicit tap.
                    boolean copied = AndroidUtilities.addToClipboard(report.getText().toString());
                    Toast.makeText(context, copied
                            ? tr("Отчёт скопирован", "Report copied")
                            : tr("Не удалось скопировать отчёт", "Could not copy report"), Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton(tr("Очистить", "Clear"), (whichDialog, which) -> {
                    if (!available(account)) { whichDialog.dismiss(); return; }
                    RebekkaCallDiagnostics.clear();
                    report.setText(RebekkaCallDiagnostics.report(account));
                    report.announceForAccessibility(tr("Локальный отчёт очищен", "Local report cleared"));
                })
                .setNegativeButton(tr("Закрыть", "Close"), (whichDialog, which) -> whichDialog.dismiss())
                .create();
        dialog.setDismissDialogByButtons(false);
        return dialog;
    }

    private static boolean available(int account) {
        return account == org.telegram.messenger.UserConfig.selectedAccount && RebekkaCallDiagnostics.isAvailable(account);
    }

    private static TextView text(Context context, String value, int size, int colorKey) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        view.setTextColor(Theme.getColor(colorKey));
        view.setGravity(Gravity.START);
        return view;
    }

    private static String tr(String ru, String en) {
        String language = LocaleController.getInstance().getCurrentLocale().getLanguage();
        return "ru".equals(language) || "uk".equals(language) || "be".equals(language) ? ru : en;
    }

    private static int dp(int value) { return AndroidUtilities.dp(value); }
}
