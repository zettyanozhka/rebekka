package org.telegram.ui.Components;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;

/** First-open compact disclosure. Leaving it never implies acceptance. */
public final class RebekkaConsentDialog extends BottomSheet {
    public interface Accept { boolean accept(); }
    private final Activity owner;
    private final Accept accept;
    private boolean accepted;

    public RebekkaConsentDialog(Activity activity, Accept callback) {
        super(activity, false);
        owner = activity;
        setOwnerActivity(activity);
        accept = callback;
        setCancelable(false);
        setCanceledOnTouchOutside(false);
        setCanDismissWithTouchOutside(false);
        setCanDismissWithSwipe(false);
        // Nested scrolling must not move/dismiss the sheet at the content edge.
        allowNestedScroll = false;
        setOnCancelListener(dialog -> { if (!accepted) owner.finish(); });
        setOnDismissListener(dialog -> { if (!accepted) owner.finish(); });
        setApplyTopPadding(false);
        setApplyBottomPadding(true);
        setBackgroundColor(Theme.getColor(Theme.key_dialogBackground));
        LinearLayout root = new LinearLayout(getContext()) {
            @Override protected void onMeasure(int width, int height) {
                int cap = RebekkaMessageSheet.compactContentHeight(this, MeasureSpec.getSize(height));
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.EXACTLY));
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(8), dp(20), dp(8));
        LinearLayout header = new LinearLayout(getContext());
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("Метрика Rebekka", 20, Theme.getColor(Theme.key_dialogTextBlack));
        title.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        header.addView(RebekkaMessageSheet.closeButton(getContext(), this::dismiss),
                new LinearLayout.LayoutParams(dp(48), dp(48)));
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));
        ScrollView scroll = new ScrollView(getContext());
        scroll.setNestedScrollingEnabled(false);
        scroll.setFillViewport(false);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, 0, dp(8), 0);
        LinearLayout content = new LinearLayout(getContext());
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(6), 0, dp(6));
        TextView subtitle = text("Бейджи, статистика и звонки", 15, Theme.getColor(Theme.key_dialogTextGray));
        LinearLayout.LayoutParams subtitleLayout = new LinearLayout.LayoutParams(-1, -2);
        subtitleLayout.setMargins(0, dp(5), 0, dp(10));
        content.addView(subtitle, subtitleLayout);
        TextView disclosure = text("После нажатия «Принять» Rebekka автоматически подключит бейджи и статистику. Коды подключения не нужны.\n\n"
                + "Для бейджей серверу Rebekka передаются ID пользователей, чьи имена видны на экране.\n\n"
                + "Если включены общий обход и «Обход для звонков», зашифрованный трафик личных звонков проходит через серверы Rebekka. Серверу видны ваш IP-адрес, адрес узла Telegram, время соединения и объём трафика. Ключи разговора остаются у участников. Метрика для звонков не нужна. Отключить этот маршрут можно в настройках Rebekka в разделе «Звонки».\n\n"
                + "В панели Rebekka будут видны Telegram ID ваших собственных вошедших аккаунтов, их публичный никнейм и отображаемое имя. Сервер сохранит дату первой регистрации каждого такого аккаунта в Rebekka. Эти данные сообщаются приложением; сервер не подтверждает владение аккаунтом.\n\n"
                + "На уже зарегистрированные установки могут приходить персональные обновления Rebekka. Они не публикуются в общей ленте; загрузку и установку всегда подтверждаешь ты. После переустановки персональный доступ нужно назначить заново.\n\n"
                + "Установки и запуски считаются по случайному ID приложения и запуска, вместе с версией Rebekka. Это отдельная статистика, не количество скачиваний или проверенных Telegram-аккаунтов.\n\n"
                + "Телефон, адресная книга, переписки и ключи Telegram не отправляются. Статистика и список собственных аккаунтов необязательны для работы бейджей: их можно отключить позже в обычных настройках «Конфиденциальность». Бейджи и звонки продолжат работать.\n\n"
                + "После выключения статистика и профили этой установки удаляются при соединении с сервером. Для защиты от запоздавших старых запросов сохраняются только хэш случайной установки и версия её выбора.\n\n"
                + "До принятия этого экрана данные профиля, статистика и запросы бейджей не отправляются. Крестик закрывает приложение без принятия и без отправки этих данных.", 16, Theme.getColor(Theme.key_dialogTextBlack));
        disclosure.setLineSpacing(dp(4), 1f);
        content.addView(disclosure, new LinearLayout.LayoutParams(-1, -2));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        Button button = new Button(getContext());
        button.setText("Принять");
        button.setTextSize(16);
        button.setAllCaps(false);
        button.setTextColor(Theme.getColor(Theme.key_featuredStickers_buttonText));
        button.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(8),
                Theme.getColor(Theme.key_featuredStickers_addButton),
                Theme.getColor(Theme.key_featuredStickers_addButtonPressed)));
        button.setMinHeight(dp(48));
        button.setGravity(Gravity.CENTER);
        button.setOnClickListener(view -> {
            button.setEnabled(false);
            if (accept.accept()) { accepted = true; dismiss(); }
            else button.setEnabled(true);
        });
        LinearLayout.LayoutParams buttonLayout = new LinearLayout.LayoutParams(-1, dp(48));
        buttonLayout.setMargins(0, dp(8), 0, 0);
        root.addView(button, buttonLayout);
        setCustomView(root);
    }

    @Override public void onBackPressed() { /* The visible X leaves without accepting. */ }

    private int dp(int value) { return AndroidUtilities.dp(value); }
    private TextView text(String value, int size, int color) {
        TextView view = new TextView(getContext());
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }
}
