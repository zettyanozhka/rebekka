package org.telegram.ui.Components;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Path;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.text.Layout;
import android.text.Spanned;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import org.telegram.messenger.RebekkaBadges;
import org.telegram.ui.ActionBar.AlertDialog;

import java.util.WeakHashMap;

/** Exact rendered-span hit testing. Ordinary name taps and scrolling keep their existing actions. */
public final class RebekkaBadgeTouch {
    private RebekkaBadgeTouch() { }
    private static final WeakHashMap<View, Press> PRESSED = new WeakHashMap<>();

    /** A layout's actual drawn transform, not the larger enclosing name/reply click area. */
    public static final class DrawnTarget {
        private Layout layout;
        private final Matrix matrix = new Matrix();
        private final Matrix inverse = new Matrix();
        private final Rect clip = new Rect();
        private final float[] point = new float[2];
        private float contentX, contentY;

        public void clear() { layout = null; }

        public void capture(Layout value, Canvas canvas, Matrix drawBaseInverse,
                            float contentX, float contentY) {
            clear();
            if (value == null || !(value.getText() instanceof Spanned)
                    || ((Spanned) value.getText()).getSpans(0, value.getText().length(),
                    RebekkaBadges.BadgeSpan.class).length == 0 || !canvas.getClipBounds(clip)) return;
            canvas.getMatrix(matrix);
            matrix.setConcat(drawBaseInverse, matrix);
            if (!matrix.invert(inverse)) return;
            this.contentX = contentX;
            this.contentY = contentY;
            layout = value;
        }

        private RebekkaBadges.BadgeSpan hit(float x, float y) {
            if (layout == null) return null;
            point[0] = x - contentX;
            point[1] = y - contentY;
            inverse.mapPoints(point);
            if (point[0] < clip.left || point[0] >= clip.right
                    || point[1] < clip.top || point[1] >= clip.bottom) return null;
            return RebekkaBadgeTouch.hit(layout, point[0], point[1]);
        }
    }

    public static void cancel(View view) { PRESSED.remove(view); }

    /** One dispatch for all drawn layouts; a second layout must not steal another's ACTION_UP. */
    public static boolean onTouch(View view, MotionEvent event, DrawnTarget[] targets) {
        if (view == null || event == null) return false;
        RebekkaBadges.BadgeSpan badge = null;
        DrawnTarget target = null;
        for (DrawnTarget candidate : targets) {
            badge = candidate.hit(event.getX(), event.getY());
            if (badge != null) { target = candidate; break; }
        }
        return dispatch(view, event, badge, target);
    }

    /** Use only on project-owned labels which have no pre-existing touch listener. */
    public static void bind(android.widget.TextView view) {
        view.setOnTouchListener((label, event) -> {
            android.widget.TextView text = (android.widget.TextView) label;
            return onTouch(label, event, text.getLayout(),
                    text.getTotalPaddingLeft() - text.getScrollX(), text.getTotalPaddingTop() - text.getScrollY());
        });
    }

    private static final class Press {
        final RebekkaBadges.BadgeSpan badge;
        final DrawnTarget target;
        final float x, y;
        boolean canceled;
        Press(RebekkaBadges.BadgeSpan badge, DrawnTarget target, float x, float y) {
            this.badge = badge; this.target = target; this.x = x; this.y = y;
        }
    }

    public static boolean onTouch(View view, MotionEvent event, Layout layout, float drawX, float drawY) {
        if (view == null || event == null) return false;
        return dispatch(view, event, hit(layout, event.getX() - drawX, event.getY() - drawY), null);
    }

    private static boolean dispatch(View view, MotionEvent event, RebekkaBadges.BadgeSpan badge, DrawnTarget target) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            PRESSED.remove(view);
            if (badge == null || event.getPointerCount() != 1) return false;
            PRESSED.put(view, new Press(badge, target, event.getX(), event.getY()));
            return true;
        }
        Press press = PRESSED.get(view);
        if (press == null) return false;
        int slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
        if (event.getPointerCount() != 1 || Math.abs(event.getX() - press.x) > slop
                || Math.abs(event.getY() - press.y) > slop) press.canceled = true;
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            PRESSED.remove(view);
            if (action == MotionEvent.ACTION_UP && !press.canceled && view.isAttachedToWindow()
                    && badge == press.badge && target == press.target) {
                show(view.getContext(), press.badge);
            }
        }
        return true;
    }

    private static RebekkaBadges.BadgeSpan hit(Layout layout, float x, float y) {
        if (layout == null || !(layout.getText() instanceof Spanned) || y < 0 || y >= layout.getHeight()) return null;
        Spanned text = (Spanned) layout.getText();
        RebekkaBadges.BadgeSpan[] spans = text.getSpans(0, text.length(), RebekkaBadges.BadgeSpan.class);
        Path path = new Path();
        RectF bounds = new RectF();
        for (RebekkaBadges.BadgeSpan badge : spans) {
            int start = text.getSpanStart(badge), end = text.getSpanEnd(badge);
            if (start < 0 || end <= start) continue;
            path.reset();
            layout.getSelectionPath(start, end, path);
            path.computeBounds(bounds, true);
            if (bounds.contains(x, y)) return badge;
        }
        return null;
    }

    private static void show(Context context, RebekkaBadges.BadgeSpan badge) {
        Context current = context;
        while (current instanceof ContextWrapper && !(current instanceof Activity)) {
            Context next = ((ContextWrapper) current).getBaseContext();
            if (next == current) break;
            current = next;
        }
        if (!(current instanceof Activity) || ((Activity) current).isFinishing()) return;
        new AlertDialog.Builder(current)
                .setTitle(badge.label.isEmpty() ? "Бейдж Rebekka" : badge.label)
                .setMessage(badge.description.isEmpty() ? "Описание этого бейджа пока не добавлено." : badge.description)
                .setPositiveButton("Понятно", null).show();
    }
}
