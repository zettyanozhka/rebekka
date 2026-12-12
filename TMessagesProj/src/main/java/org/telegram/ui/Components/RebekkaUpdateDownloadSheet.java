package org.telegram.ui.Components;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.voip.VoIPService;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.VoIPFragment;

/** Compact presentation only. Closing this sheet never cancels a download or installs an APK. */
public final class RebekkaUpdateDownloadSheet extends BottomSheet {
    private final TextView status;
    private final TextView detail;
    private final ProgressBar progress;
    private final Button primary;
    private final Runnable onReleased;
    private boolean released;
    private final Runnable safetyTick = new Runnable() {
        @Override public void run() {
            if (released || !isShowing()) return;
            Activity owner = getOwnerActivity();
            if (owner == null || owner.isFinishing() || owner.isDestroyed()
                    || ApplicationLoader.mainInterfacePaused || SharedConfig.appLocked
                    || SharedConfig.isWaitingForPasscodeEnter || VoIPService.getSharedInstance() != null
                    || VoIPFragment.getInstance() != null) {
                dismiss();
                return;
            }
            AndroidUtilities.runOnUIThread(this, 500);
        }
    };

    public RebekkaUpdateDownloadSheet(Activity activity, String title, Runnable onReleased) {
        this(activity, title, onReleased, null);
    }

    public RebekkaUpdateDownloadSheet(Activity activity, String title, Runnable onReleased, Runnable onPostpone) {
        super(activity, false);
        setOwnerActivity(activity);
        this.onReleased = onReleased;
        setCancelable(false);
        setCanceledOnTouchOutside(false);
        setCanDismissWithTouchOutside(false);
        setCanDismissWithSwipe(false);
        allowNestedScroll = false;
        setApplyTopPadding(false);
        setApplyBottomPadding(true);
        setBackgroundColor(Theme.getColor(Theme.key_dialogBackground));

        LinearLayout root = new LinearLayout(activity) {
            @Override protected void onMeasure(int width, int height) {
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(
                        RebekkaMessageSheet.compactContentHeight(this, MeasureSpec.getSize(height)), MeasureSpec.EXACTLY));
            }
        };
        root.setTag("rebekka_download_sheet");
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(8), dp(20), dp(8));
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(dp(48));
        TextView heading = text(activity, title, 20, Theme.key_dialogTextBlack);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));

        ScrollView scroll = new ScrollView(activity);
        scroll.setNestedScrollingEnabled(false);
        scroll.setFillViewport(false);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(8), 0, dp(8));
        status = text(activity, "", 17, Theme.key_dialogTextBlack);
        status.setTag("rebekka_download_status");
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(status, new LinearLayout.LayoutParams(-1, -2));
        progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progress.setTag("rebekka_download_progress");
        progress.setMax(100);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(Theme.getColor(Theme.key_dialogTextBlue)));
        progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Theme.getColor(Theme.key_dialogTextBlue)));
        LinearLayout.LayoutParams barLayout = new LinearLayout.LayoutParams(-1, dp(8));
        barLayout.topMargin = dp(14);
        barLayout.bottomMargin = dp(12);
        content.addView(progress, barLayout);
        detail = text(activity, "", 14, Theme.key_dialogTextGray);
        detail.setTag("rebekka_download_detail");
        detail.setLineSpacing(dp(3), 1);
        content.addView(detail, new LinearLayout.LayoutParams(-1, -2));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        primary = new Button(activity);
        primary.setTag("rebekka_download_action");
        primary.setAllCaps(false);
        primary.setTextSize(16);
        primary.setMinHeight(dp(48));
        primary.setTextColor(Theme.getColor(Theme.key_featuredStickers_buttonText));
        GradientDrawable background = new GradientDrawable();
        background.setColor(Theme.getColor(Theme.key_dialogTextBlue));
        background.setCornerRadius(dp(28));
        primary.setBackground(background);
        LinearLayout actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button later = new Button(activity);
        later.setTag("rebekka_download_later");
        later.setAllCaps(false);
        later.setTextSize(16);
        later.setMinHeight(dp(48));
        String language = org.telegram.messenger.LocaleController.getInstance().getCurrentLocale().getLanguage();
        later.setText("ru".equals(language) || "uk".equals(language) || "be".equals(language) ? "Позже" : "Later");
        later.setTextColor(Theme.getColor(Theme.key_dialogTextBlue));
        GradientDrawable laterBackground = new GradientDrawable();
        laterBackground.setColor(Theme.getColor(Theme.key_dialogBackgroundGray));
        laterBackground.setCornerRadius(dp(28));
        later.setBackground(laterBackground);
        later.setOnClickListener(view -> {
            if (released) return;
            if (onPostpone != null) onPostpone.run();
            dismiss();
        });
        LinearLayout.LayoutParams laterLayout = new LinearLayout.LayoutParams(0, -1, 1);
        laterLayout.setMarginEnd(dp(8));
        actions.addView(later, laterLayout);
        actions.addView(primary, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams buttonLayout = new LinearLayout.LayoutParams(-1, dp(48));
        buttonLayout.topMargin = dp(8);
        root.addView(actions, buttonLayout);
        setCustomView(root);
    }

    public void render(String stateText, String detailText, int percent, boolean indeterminate,
                       String actionLabel, Runnable action, boolean enabled) {
        if (released) return;
        status.setText(stateText);
        detail.setText(detailText);
        progress.setIndeterminate(indeterminate);
        if (!indeterminate) progress.setProgress(Math.max(0, Math.min(100, percent)));
        primary.setText(actionLabel);
        primary.setEnabled(enabled);
        primary.setAlpha(enabled ? 1 : .55f);
        primary.setOnClickListener(view -> { if (!released && action != null) action.run(); });
    }

    @Override public void show() {
        if (!RebekkaMessageSheet.mayShow(this)) return;
        super.show();
        if (isShowing()) {
            RebekkaMessageSheet.markShowing(this);
            AndroidUtilities.runOnUIThread(safetyTick, 500);
        }
    }

    @Override public void dismiss() { releasePresentation(); super.dismiss(); }
    @Override public void dismissInternal() { releasePresentation(); super.dismissInternal(); RebekkaMessageSheet.releaseShowing(this); }
    @Override protected boolean canDismissWithTouchOutside() { return false; }
    @Override protected boolean canDismissWithSwipe() { return false; }
    @Override protected boolean canSwipeToBack(android.view.MotionEvent event) { return false; }
    @Override protected void onDismissWithTouchOutside() { /* Later is the only postpone control. */ }
    @Override public void cancel() { /* Android cancellation must not hide or cancel a transfer. */ }
    @Override public void onBackPressed() { /* Back must not cancel or postpone a download. */ }

    private void releasePresentation() {
        if (released) return;
        released = true;
        AndroidUtilities.cancelRunOnUIThread(safetyTick);
        if (onReleased != null) onReleased.run();
    }

    private static int dp(int value) { return AndroidUtilities.dp(value); }
    private static TextView text(Activity activity, String value, int size, int key) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(Theme.getColor(key));
        return view;
    }
}
