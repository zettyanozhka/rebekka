package org.telegram.ui.Components;

import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.TextView;

import org.telegram.messenger.RebekkaAppearance;
import org.telegram.ui.ActionBar.SimpleTextView;

import java.util.WeakHashMap;

/** Applies user typography to native views, including recycled and late-created rows.
 *  Never modifies message text, spans, account data, or transport configuration. */
public final class RebekkaViewAppearance {
    private RebekkaViewAppearance() {}
    private static final WeakHashMap<View, Boolean> attached = new WeakHashMap<>();
    private static final WeakHashMap<TextView, Size> sizes = new WeakHashMap<>();
    private static final WeakHashMap<TextView, Boolean> manualScale = new WeakHashMap<>();

    public static void excludeScale(TextView view) { manualScale.put(view, Boolean.TRUE); }

    private static final class Size {
        float base, applied;
        Size(float value) { base = applied = value; }
    }

    public static void attach(View root) {
        if (root == null || attached.containsKey(root)) return;
        attached.put(root, Boolean.TRUE);
        root.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() { apply(root); }
        });
        apply(root);
    }

    public static void apply(View root) {
        if (root == null) return;
        if (root instanceof TextView) {
            TextView text = (TextView) root;
            Typeface previous = text.getTypeface();
            // Code, passwords and explicit monospace fields retain their meaningful typography.
            if (previous != Typeface.MONOSPACE
                    && !(text.getTransformationMethod() instanceof android.text.method.PasswordTransformationMethod)) {
                RebekkaAppearance.applyTypeface(text);
            }
            if (!manualScale.containsKey(text)) {
            float current = text.getTextSize();
            Size size = sizes.get(text);
            if (size == null) {
                size = new Size(current);
                sizes.put(text, size);
            } else if (Math.abs(current - size.applied) > .5f) {
                // Some Telegram cells deliberately reset their absolute size when recycled.
                size.base = current;
            }
            float target = size.base * RebekkaAppearance.getTextScale();
            size.applied = target;
            if (Math.abs(current - target) > .25f) {
                text.setTextSize(TypedValue.COMPLEX_UNIT_PX, target);
            }
            }
        } else if (root instanceof SimpleTextView) {
            SimpleTextView text = (SimpleTextView) root;
            text.setTypeface(text.getTextPaint().getTypeface());
        } else if (root instanceof AnimatedTextView) {
            AnimatedTextView text = (AnimatedTextView) root;
            text.setTypeface(text.getPaint().getTypeface());
        } else if (root instanceof NumberTextView) {
            NumberTextView text = (NumberTextView) root;
            text.setTypeface(text.getTextPaint().getTypeface());
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) apply(group.getChildAt(i));
        }
    }
}
