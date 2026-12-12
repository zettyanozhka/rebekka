package org.telegram.ui.Components.voip;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.RebekkaAppearance;

public class VoIPButtonsLayout extends FrameLayout {

    public VoIPButtonsLayout(@NonNull Context context) {
        super(context);
        setWillNotDraw(!RebekkaAppearance.isMaterial3());
    }

    private final Paint materialPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF materialBounds = new RectF();

    @Override
    protected void onDraw(Canvas canvas) {
        if (RebekkaAppearance.isMaterial3()) {
            materialPaint.setColor(0xF026232D);
            materialBounds.set(AndroidUtilities.dp(8), 0, getWidth() - AndroidUtilities.dp(8), getHeight() - AndroidUtilities.dp(4));
            canvas.drawRoundRect(materialBounds, AndroidUtilities.dp(28), AndroidUtilities.dp(28), materialPaint);
        }
        super.onDraw(canvas);
    }

    int visibleChildCount;
    int childWidth;
    int childPadding;

    private int childSize = 68;
    private boolean startPadding = true;

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (!isEnabled()) {
            return false;
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);

        visibleChildCount = 0;
        for (int i = 0; i < getChildCount(); i++) {
            if (getChildAt(i).getVisibility() != View.GONE) {
                visibleChildCount++;
            }
        }
        childWidth = AndroidUtilities.dp(childSize);
        int maxChildHeigth = 0;
        childPadding = (width / getChildCount() - childWidth) / 2;
        for (int i = 0; i < getChildCount(); i++) {
            if (getChildAt(i).getVisibility() != View.GONE) {
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(childWidth, MeasureSpec.EXACTLY), heightMeasureSpec);
                if (getChildAt(i).getMeasuredHeight() > maxChildHeigth) {
                    maxChildHeigth = getChildAt(i).getMeasuredHeight();
                }
            }
        }

        int h = Math.max(maxChildHeigth, AndroidUtilities.dp(80)) + (RebekkaAppearance.isMaterial3() ? AndroidUtilities.dp(24) : 0);
        setMeasuredDimension(width, h);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        final int childTop = RebekkaAppearance.isMaterial3() ? AndroidUtilities.dp(12) : 0;
        if (startPadding) {
            int startFrom = (int) ((getChildCount() - visibleChildCount) / 2f * (childWidth + childPadding * 2));
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() != View.GONE) {
                    child.layout(startFrom + childPadding, childTop, startFrom + childPadding + child.getMeasuredWidth(), childTop + child.getMeasuredHeight());
                    startFrom += childPadding * 2 + child.getMeasuredWidth();
                }
            }
        } else  {
            int padding = visibleChildCount > 0 ? (getMeasuredWidth() - childWidth) / (visibleChildCount - 1) : 0;
            int k = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() != View.GONE) {
                    child.layout(k * padding, childTop, k * padding + child.getMeasuredWidth(), childTop + child.getMeasuredHeight());
                    k++;
                }
            }
        }
    }

    public void setChildSize(int childSize) {
        this.childSize = childSize;
    }

    public void setUseStartPadding(boolean startPadding) {
        this.startPadding = startPadding;
    }
}
