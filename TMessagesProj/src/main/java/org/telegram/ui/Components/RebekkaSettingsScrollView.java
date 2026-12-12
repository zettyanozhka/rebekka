package org.telegram.ui.Components;

import android.content.Context;
import android.widget.ScrollView;

/** Restores settings scroll after layout, before the first drawn frame of rebuilt content. */
public final class RebekkaSettingsScrollView extends ScrollView {
    private int pendingY = -1;

    public RebekkaSettingsScrollView(Context context) {
        super(context);
        setSaveEnabled(false); // the owning fragment retains its explicit position across view rebuilds
    }

    public int getRestorableScrollY() { return pendingY >= 0 ? pendingY : getScrollY(); }

    public void restorePosition(int y) {
        pendingY = Math.max(0, y);
        requestLayout();
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        // Late-created rows must have their final font/scale before we calculate
        // the range used by onLayout, not one global-layout callback afterwards.
        RebekkaViewAppearance.apply(this);
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (pendingY >= 0) {
            int position = pendingY;
            pendingY = -1;
            scrollTo(0, position);
        }
    }
}
