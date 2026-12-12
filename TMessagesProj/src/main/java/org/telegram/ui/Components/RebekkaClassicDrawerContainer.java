/* Rebekka, GPL-2.0-or-later, compatible with Telegram's native navigation container. */
package org.telegram.ui.Components;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.core.view.ViewCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.RebekkaAppearance;
import org.telegram.messenger.RebekkaClassicDrawerState;
import org.telegram.ui.ActionBar.DrawerLayoutContainer;

import java.util.function.BooleanSupplier;

/**
 * Actual persistent sliding drawer, not a Dialog. Keeps current Telegram 12.10 inset/navigation
 * handling in its parent; only the classic overlay and edge gesture are added here.
 */
public final class RebekkaClassicDrawerContainer extends DrawerLayoutContainer {
    private final FrameLayout overlay;
    private final View scrim;
    private final FrameLayout drawer;
    private final int touchSlop;
    private BooleanSupplier canOpen = () -> false;
    private Runnable prepareContent;
    private ValueAnimator animator;
    private float progress;
    private float downX, downY, startProgress, previousX, velocityX;
    private long previousTime;
    private int pointerId = -1;
    private boolean candidate, dragging;
    private Runnable afterClose;

    public RebekkaClassicDrawerContainer(Context context) {
        super(context);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        overlay = new FrameLayout(context);
        overlay.setVisibility(GONE);
        overlay.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        scrim = new View(context);
        scrim.setBackgroundColor(0x99000000);
        scrim.setContentDescription("Закрыть меню / Close menu");
        scrim.setOnClickListener(v -> closeDrawer(true));
        overlay.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        drawer = new FrameLayout(context);
        drawer.setBackgroundColor(Color.WHITE);
        drawer.setClickable(true);
        drawer.setElevation(AndroidUtilities.dp(8));
        overlay.addView(drawer, new FrameLayout.LayoutParams(AndroidUtilities.dp(280), -1, Gravity.LEFT));
        super.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
    }

    public void configure(BooleanSupplier predicate, Runnable prepare) {
        canOpen = predicate == null ? () -> false : predicate;
        prepareContent = prepare;
    }

    public void setDrawerContent(View content) {
        drawer.removeAllViews();
        if (content.getParent() instanceof ViewGroup) ((ViewGroup) content.getParent()).removeView(content);
        drawer.addView(content, new FrameLayout.LayoutParams(-1, -1));
        ViewCompat.requestApplyInsets(content);
    }

    public boolean openDrawer(boolean animated) {
        if (!canOpen.getAsBoolean()) return false;
        if (progress == 0 && prepareContent != null) prepareContent.run();
        afterClose = null;
        overlay.bringToFront();
        overlay.setVisibility(VISIBLE);
        overlay.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        AndroidUtilities.hideKeyboard(this);
        animateTo(1, animated);
        return true;
    }

    public void closeDrawer(boolean animated) { afterClose = null; animateTo(0, animated); }
    public void closeDrawerThen(Runnable action) { afterClose = action; animateTo(0, true); }
    public boolean isDrawerVisible() { return progress > 0 || overlay.getVisibility() == VISIBLE; }
    public float getDrawerProgress() { return progress; }
    public View getDrawerContent() { return drawer.getChildCount() == 0 ? null : drawer.getChildAt(0); }

    private int drawerWidth() {
        return RebekkaClassicDrawerState.width(getWidth(), AndroidUtilities.dp(280), AndroidUtilities.dp(56));
    }

    private void applyProgress(float value) {
        progress = RebekkaClassicDrawerState.clamp(value);
        drawer.setTranslationX((progress - 1) * drawerWidth());
        scrim.setAlpha(progress);
        if (progress > 0) overlay.setVisibility(VISIBLE);
        invalidate();
    }

    private void animateTo(float target, boolean animated) {
        if (animator != null) { animator.cancel(); animator = null; }
        boolean animations = animated && RebekkaAppearance.isAnimationEnabled()
                && (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled());
        if (!animations || progress == target) { applyProgress(target); settled(target); return; }
        ValueAnimator next = ValueAnimator.ofFloat(progress, target);
        animator = next;
        next.setDuration((long) (180 + 100 * Math.abs(progress - target)));
        next.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        next.addUpdateListener(a -> {
            if (animator != next) return;
            float value = (Float) a.getAnimatedValue();
            applyProgress(value);
            if (a.getAnimatedFraction() >= 1) { animator = null; settled(target); }
        });
        next.start();
    }

    private void settled(float target) {
        if (target == 0) {
            overlay.setVisibility(GONE);
            overlay.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            Runnable action = afterClose; afterClose = null;
            if (action != null) action.run();
        } else {
            drawer.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
        }
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        super.onMeasure(widthSpec, heightSpec);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) drawer.getLayoutParams();
        int width = RebekkaClassicDrawerState.width(MeasureSpec.getSize(widthSpec), AndroidUtilities.dp(280), AndroidUtilities.dp(56));
        if (params.width != width) { params.width = width; drawer.setLayoutParams(params); }
        if (overlay.getVisibility() != GONE) overlay.measure(widthSpec, heightSpec);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        applyProgress(progress);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            pointerId = event.getPointerId(0);
            downX = previousX = event.getX(); downY = event.getY();
            previousTime = event.getEventTime(); velocityX = 0;
            startProgress = progress;
            candidate = isDrawerVisible() || (downX <= AndroidUtilities.dp(24) && canOpen.getAsBoolean());
            dragging = false;
        } else if (action == MotionEvent.ACTION_MOVE && candidate) {
            int index = event.findPointerIndex(pointerId);
            if (index < 0) { candidate = false; return false; }
            float dx = event.getX(index) - downX, dy = event.getY(index) - downY;
            if (!dragging && Math.abs(dy) > touchSlop && Math.abs(dy) > Math.abs(dx)) candidate = false;
            if (candidate && !dragging && Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.3f
                    && (progress > 0 || dx > 0)) {
                if (animator != null) { animator.cancel(); animator = null; }
                if (progress == 0 && prepareContent != null) prepareContent.run();
                overlay.bringToFront(); overlay.setVisibility(VISIBLE);
                overlay.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
                dragging = true;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            }
            if (dragging) return true;
        } else if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) {
            candidate = false;
        }
        return dragging || super.onInterceptTouchEvent(event);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!dragging) return isDrawerVisible();
        int index = event.findPointerIndex(pointerId);
        if (index < 0 || event.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN) {
            dragging = candidate = false; animateTo(startProgress >= .5f ? 1 : 0, true); return true;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            float x = event.getX(index);
            long elapsed = event.getEventTime() - previousTime;
            if (elapsed > 0) velocityX = (x - previousX) * 1000 / elapsed;
            previousX = x; previousTime = event.getEventTime();
            applyProgress(RebekkaClassicDrawerState.dragged(startProgress, x - downX, drawerWidth()));
        } else if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            if (event.getEventTime() - previousTime > 100) velocityX = 0;
            boolean open = event.getActionMasked() == MotionEvent.ACTION_CANCEL ? startProgress >= .5f
                    : RebekkaClassicDrawerState.settleOpen(progress, velocityX, AndroidUtilities.dp(350));
            dragging = candidate = false;
            animateTo(open ? 1 : 0, true);
        }
        return true;
    }

    @Override protected void onDetachedFromWindow() {
        if (animator != null) animator.cancel();
        animator = null; afterClose = null; dragging = candidate = false;
        super.onDetachedFromWindow();
    }
}
