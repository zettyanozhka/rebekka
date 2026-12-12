package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.RebekkaAppearance;
import org.telegram.messenger.RebekkaDeletedStyle;
import org.telegram.ui.ActionBar.Theme;

/** Clearly labelled, non-interactive examples. Never inserted in a real chat or account database. */
public final class RebekkaConversationPreview extends LinearLayout {
    public RebekkaConversationPreview(Context context, boolean showDeleted) {
        super(context);
        setOrientation(VERTICAL);
        int p = AndroidUtilities.dp(12);
        setPadding(p, p, p, p);
        setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        addView(label(tr("Пример переписки · не настоящий чат", "Conversation preview · not a real chat"), 11,
                Theme.getColor(Theme.key_windowBackgroundWhiteGrayText), false), LayoutHelper.createLinear(-1, -2, 0, 0, 0, 10));
        bubble("nomielua", tr("Саня, как тебе новая Rebekka?", "Sanya, how do you like the new Rebekka?"), false, false, null);
        bubble("саня зеттикс", tr("nomielua, теперь всё моё: маленькая r, любимая тема и старое меню ✨", "nomielua, now it feels like mine: the little r, my theme and the classic menu ✨"), true, false,
                tr("nomielua\nСаня, как тебе новая Rebekka?", "nomielua\nSanya, how do you like the new Rebekka?"));
        if (showDeleted) bubble("nomielua", tr("Rebekka, бережно сохрани этот момент 💜", "Rebekka, keep this moment safe 💜"), false, true, null);
    }

    private static String tr(String ru, String en) {
        String language = LocaleController.getInstance().getCurrentLocale().getLanguage();
        return "ru".equals(language) || "uk".equals(language) || "be".equals(language) ? ru : en;
    }

    private TextView label(CharSequence value, int size, int color, boolean bold) {
        TextView text = new TextView(getContext());
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setTypeface(RebekkaAppearance.getTypefaceForStyle(bold ? Typeface.BOLD : Typeface.NORMAL));
        return text;
    }

    private void bubble(String name, String body, boolean outgoing, boolean deleted, String reply) {
        LinearLayout bubble = new LinearLayout(getContext());
        bubble.setOrientation(VERTICAL);
        bubble.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(9), AndroidUtilities.dp(12), AndroidUtilities.dp(7));
        GradientDrawable background = new GradientDrawable();
        background.setColor(Theme.getColor(outgoing ? Theme.key_chat_outBubble : Theme.key_chat_inBubble));
        background.setCornerRadius(AndroidUtilities.dp(14));
        bubble.setBackground(background);
        bubble.setAlpha(deleted && RebekkaDeletedStyle.dim() ? .7f : 1f);
        int foreground = Theme.getColor(outgoing ? Theme.key_chat_messageTextOut : Theme.key_chat_messageTextIn);
        int accent = Theme.getColor(outgoing ? Theme.key_chat_outReplyLine : Theme.key_chat_inReplyLine);
        bubble.addView(label(name, 12, accent, true));
        if (reply != null) {
            TextView quote = label(reply, 12, foreground, false);
            quote.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(5), AndroidUtilities.dp(4), AndroidUtilities.dp(5));
            GradientDrawable quoteBackground = new GradientDrawable();
            quoteBackground.setColor(RebekkaDeletedStyle.plainReplies() ? android.graphics.Color.TRANSPARENT : Theme.multAlpha(accent, .12f));
            quoteBackground.setCornerRadius(AndroidUtilities.dp(5));
            quote.setBackground(quoteBackground);
            bubble.addView(quote, LayoutHelper.createLinear(-1, -2, 0, 5, 0, 5));
        }
        bubble.addView(label(body, 14, foreground, false), LayoutHelper.createLinear(-1, -2, 0, 4, 0, 0));
        CharSequence time = deleted ? RebekkaDeletedStyle.decorateTime("10:24") : outgoing ? "10:23  ✓✓" : "10:22";
        TextView timestamp = label(time, 11, Theme.getColor(outgoing ? Theme.key_chat_outTimeText : Theme.key_chat_inTimeText), false);
        timestamp.setGravity(Gravity.END);
        bubble.addView(timestamp, LayoutHelper.createLinear(-1, -2, 0, 5, 0, 0));
        if (deleted) bubble.setContentDescription(RebekkaDeletedStyle.deletedLabel() + ". " + name + ": " + body);
        addView(bubble, LayoutHelper.createLinear(-1, -2, outgoing ? 28 : 0, 0, outgoing ? 0 : 28, 9));
    }

    @Override public boolean onInterceptTouchEvent(android.view.MotionEvent event) { return true; }
}
