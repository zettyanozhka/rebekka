package org.telegram.messenger;

import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import org.telegram.messenger.rebekka.RebekkaTextPolicy;

public final class RebekkaTextFilter {
    private RebekkaTextFilter() { }
    public static String apply(String text) {
        return RebekkaFeatures.filterZalgo() ? RebekkaTextPolicy.filter(text) : text;
    }
    public static CharSequence apply(CharSequence text) {
        if (!RebekkaFeatures.filterZalgo() || text == null) return text;
        String before = text.toString(), after = RebekkaTextPolicy.filter(before);
        if (after == before) return text;
        if (!(text instanceof Spanned)) return after;
        SpannableString copy = new SpannableString(after);
        // Copy exact endpoints, including spans covering only a replaced mark.
        TextUtils.copySpansFrom((Spanned) text, 0, text.length(), Object.class, copy, 0);
        return copy;
    }
}
