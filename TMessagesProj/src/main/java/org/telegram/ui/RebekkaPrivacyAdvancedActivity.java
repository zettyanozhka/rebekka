package org.telegram.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.RebekkaHistory;
import org.telegram.messenger.RebekkaPrivacy;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Switch;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;

/** Native opt-in controls. No remote account lookup, media copying or automatic import/export. */
public final class RebekkaPrivacyAdvancedActivity extends BaseFragment {
    private static final int IMPORT_HISTORY = 7481;
    private LinearLayout content;
    private LinearLayout journalView;
    private org.telegram.ui.Components.RebekkaSettingsScrollView scroll;
    private Context context;
    private boolean importing;
    private int importAccount = -1;
    private long importOwner;

    private static String tr(String ru, String en) {
        String language = LocaleController.getInstance().getCurrentLocale().getLanguage();
        return "ru".equals(language) || "uk".equals(language) || "be".equals(language) ? ru : en;
    }

    @Override public View createView(Context context) {
        final int restoredY = scroll == null ? 0 : scroll.getRestorableScrollY();
        this.context = context;
        actionBar.setBackButtonImage(org.telegram.messenger.R.drawable.ic_ab_back);
        actionBar.setTitle(tr("Приватность", "Privacy"));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) { if (id == -1) finishFragment(); }
        });
        FrameLayout frame = new FrameLayout(context);
        fragmentView = frame;
        frame.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        scroll = new org.telegram.ui.Components.RebekkaSettingsScrollView(context);
        scroll.restorePosition(restoredY);
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(12), 0, dp(24));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        frame.addView(scroll, LayoutHelper.createFrame(-1, -1));
        fill();
        return frame;
    }

    private void fill() {
        if (content == null) return;
        final int oldY = scroll.getRestorableScrollY();
        // Keep the existing range while the journal is loaded off the UI thread.
        // Otherwise the first layout clamps a deep scroll to the empty journal.
        final int journalHeight = journalView == null ? 0
                : Math.max(journalView.getHeight(), journalView.getMinimumHeight());
        content.removeAllViews();
        heading(tr("Призрак: фиксация опций", "Ghost: lock configured values"));
        toggle(tr("Режим призрака", "Ghost mode"), tr("Главный выключатель всегда отключает все ограничения Ghost", "Master OFF always disables all Ghost restrictions"), RebekkaPrivacy.isGhostEnabled(), () -> { RebekkaPrivacy.setGhostEnabled(!RebekkaPrivacy.isGhostEnabled()); fill(); });
        lockable("readMessages", tr("Не читать сообщения", "Do not send message reads"), RebekkaPrivacy.isReadMessagesOptionEnabled(), () -> RebekkaPrivacy.setReadMessagesHidden(!RebekkaPrivacy.isReadMessagesOptionEnabled()));
        lockable("readStories", tr("Не читать истории", "Do not send story reads"), RebekkaPrivacy.isReadStoriesOptionEnabled(), () -> RebekkaPrivacy.setReadStoriesHidden(!RebekkaPrivacy.isReadStoriesOptionEnabled()));
        lockable("online", tr("Не отправлять онлайн", "Do not send online"), RebekkaPrivacy.isOnlineOptionEnabled(), () -> RebekkaPrivacy.setOnlineHidden(!RebekkaPrivacy.isOnlineOptionEnabled()));
        lockable("typing", tr("Не отправлять «печатает»", "Do not send typing"), RebekkaPrivacy.isTypingOptionEnabled(), () -> RebekkaPrivacy.setTypingHidden(!RebekkaPrivacy.isTypingOptionEnabled()));
        lockable("autoOffline", tr("Автоматический офлайн", "Automatic offline"), RebekkaPrivacy.isAutoOfflineEnabled(), () -> {
            if (RebekkaPrivacy.isAutoOfflineEnabled()) RebekkaPrivacy.setAutoOfflineEnabled(false);
            else showDialog(new AlertDialog.Builder(getParentActivity()).setTitle(tr("Автоматический офлайн", "Automatic offline"))
                    .setMessage(tr("Реагирует на фактически полученный собственный online-статус. Меняет статус аккаунта и может затронуть другие ваши клиенты. Не гарантирует невидимость.", "Responds to an actually received self-online update. Changes account status and may affect your other clients. Does not guarantee invisibility."))
                    .setPositiveButton(tr("Включить", "Enable"), (d, w) -> { RebekkaPrivacy.setAutoOfflineEnabled(true); fill(); }).setNegativeButton(tr("Отмена", "Cancel"), null).create());
        });
        note(tr("Долгое нажатие фиксирует/освобождает текущее значение. Это защита от случайного переключения, не PIN и не принудительный Ghost при выключенном master. Секретные чаты и TTL-процессы не подменяются.", "Long-press locks/unlocks the current value. This prevents accidental changes; it is not a PIN and never overrides master OFF. Secret-chat and TTL protocols are not altered."));
        toggle(tr("Читать при реакции", "Read when reacting"), tr("При реальной отправке реакции на уже открытое входящее сообщение private cloud DM; только при Ghost + скрытом чтении", "On an actual reaction to an already locally read incoming private-cloud message; requires Ghost and hidden reads"), RebekkaPrivacy.isReadOnReactionEnabled(), () -> { RebekkaPrivacy.setReadOnReactionEnabled(!RebekkaPrivacy.isReadOnReactionEnabled()); fill(); });

        heading(tr("Шпион: только наблюдённые данные", "Local history: observed data only"));
        toggle(tr("Локальный журнал", "Local journal"), tr("Новый полученный обычный текст. Выключение останавливает новые записи, не очищает старые", "Newly received ordinary text. OFF stops new recording without clearing existing history"), RebekkaHistory.isEnabled(), () -> {
            if (RebekkaHistory.isEnabled()) { RebekkaHistory.setEnabled(false); fill(); }
            else showDialog(new AlertDialog.Builder(getParentActivity()).setTitle(tr("Включить журнал?", "Enable local journal?"))
                    .setMessage(tr("Закрытая папка Rebekka: до 500 событий и 500 снимков, 512 КиБ, семь дней при обращении к журналу. Секретные, TTL, одноразовые, защищённые сообщения и медиа не сохраняются. Это не восстановление никогда не полученного текста.", "Private Rebekka directory: 500 events and 500 baselines, 512 KiB, seven-day cleanup on journal access. Secret, TTL, one-shot, protected messages and media are excluded. This cannot recover text never received by this client."))
                    .setPositiveButton(tr("Включить", "Enable"), (d, w) -> { RebekkaHistory.setEnabled(true); fill(); }).setNegativeButton(tr("Отмена", "Cancel"), null).create());
        });
        toggle(tr("Сохранять историю правок", "Keep observed edits"), tr("Только версии, полученные после включения. При OFF новая правка заменяет сохранённый текст без истории версий", "Only versions received after enabling. With OFF, a newly observed edit replaces saved text without revisions"), RebekkaHistory.isSaveEditsEnabled(), () -> { RebekkaHistory.setSaveEditsEnabled(!RebekkaHistory.isSaveEditsEnabled()); fill(); });
        toggle(tr("Сохранять удалённый текст", "Keep observed deleted text"), tr("Только ранее полученный текст. При OFF наблюдаемое удаление очищает его обычные записи", "Only previously received text. With OFF, an observed deletion removes its ordinary text entries"), RebekkaHistory.isSaveDeletedEnabled(), () -> { RebekkaHistory.setSaveDeletedEnabled(!RebekkaHistory.isSaveDeletedEnabled()); fill(); });
        toggle(tr("Сохранять в чатах с ботами", "Record bot chats"), tr("Отдельное согласие на входящий текст и события в личных чатах с известными ботами", "Separate opt-in for incoming text and observations in private chats with known bots"), RebekkaHistory.isSaveBotsEnabled(), () -> { RebekkaHistory.setSaveBotsEnabled(!RebekkaHistory.isSaveBotsEnabled()); fill(); });
        toggle(tr("Наблюдаемое чтение", "Observed read updates"), tr("Время получения read-outbox update и верхний ID. НЕ точная дата чтения каждого сообщения", "Time this client received a read-outbox update and its upper message ID. NOT each message's exact read date"), RebekkaHistory.isObserveReadEnabled(), () -> { RebekkaHistory.setObserveReadEnabled(!RebekkaHistory.isObserveReadEnabled()); fill(); });
        toggle(tr("Наблюдаемый онлайн", "Observed online updates"), tr("Только реально полученный online update. Не раскрывает скрытое посещение, не запрашивает данные; не чаще раза в минуту на человека", "Only an actually received online update. No hidden-last-seen lookup or extra requests; at most once per minute per person"), RebekkaHistory.isObserveOnlineEnabled(), () -> { RebekkaHistory.setObserveOnlineEnabled(!RebekkaHistory.isObserveOnlineEnabled()); fill(); });
        note(tr("Все новые опции по умолчанию выключены и запись требует включённого журнала. Изменение опций само по себе не стирает уже записанное. Импортированные записи всегда отдельные и не используются как доказательства или исходные снимки.", "All new options default OFF and recording requires the journal master. Changing an option does not itself erase existing data. Imported entries remain separate and never become evidence or baselines."));
        heading(tr("Импорт JSON", "JSON import"));
        action(tr("Импортировать в текущий аккаунт", "Import into current account"), importing ? tr("Проверка…", "Checking…") : tr("До 512 КиБ · собственный ownerId · явная метка «Импорт»", "Up to 512 KiB · matching ownerId · explicit Imported marker"), this::startImport);
        note(tr("Принимается только формат Rebekka v1 для того же аккаунта, до 500 событий. Записи из файла не проверены Telegram: всегда помечены «Импорт», не меняют сообщения и не участвуют в истории правок/удалений. Старше семи дней пропускаются. Общий лимит может вытеснить старейшие записи. Вложения не импортируются.", "Only Rebekka v1 for the same account, up to 500 events. File entries are not verified by Telegram: always marked Imported, never alter messages or become edit/deletion baselines. Records older than seven days are skipped. The shared limit can evict oldest entries. No attachment import."));
        heading(tr("Последние события текущего аккаунта", "Current account's recent events"));
        LinearLayout journal = new LinearLayout(context);
        journal.setOrientation(LinearLayout.VERTICAL);
        journal.setMinimumHeight(journalHeight);
        journalView = journal;
        content.addView(journal, LayoutHelper.createLinear(-1, -2));
        final int account = currentAccount;
        final long owner = UserConfig.getInstance(account).getClientUserId();
        scroll.restorePosition(oldY);
        Utilities.globalQueue.postRunnable(() -> {
            List<RebekkaHistory.Entry> entries = RebekkaHistory.getRecent(account, 30);
            AndroidUtilities.runOnUIThread(() -> {
                if (isFinishing() || journal != journalView || journal.getParent() == null
                        || currentAccount != account || UserConfig.getInstance(account).getClientUserId() != owner) return;
                if (entries.isEmpty()) journal.addView(text(tr("Пока пусто", "Nothing yet"), 13, false));
                for (RebekkaHistory.Entry entry : entries) {
                    String event = "edited".equals(entry.event) ? tr("Правка", "Edited") : "deleted".equals(entry.event) ? tr("Удаление", "Deleted")
                            : "read_observed".equals(entry.event) ? tr("Получен read update (не точная дата)", "Read update observed (not exact date)")
                            : "online_observed".equals(entry.event) ? tr("Наблюдался online update", "Online update observed") : tr("Получено", "Received");
                    String prefix = "imported".equals(entry.origin) ? tr("[Импорт — не подтверждено] ", "[Imported — unverified] ") : "";
                    TextView line = text(prefix + event + " · " + entry.dialogId + "/" + entry.messageId + " · " + android.text.format.DateFormat.format("dd.MM HH:mm:ss", entry.timestamp)
                            + (entry.before.isEmpty() ? "" : "\n" + entry.before) + (entry.after.isEmpty() ? "" : "\n" + entry.after), 12, false);
                    journal.addView(line, LayoutHelper.createLinear(-1, -2, 16, 8, 16, 8));
                }
                journal.setMinimumHeight(0);
            });
        });
    }

    private void lockable(String key, String label, boolean checked, Runnable change) {
        boolean locked = RebekkaPrivacy.isOptionLocked(key);
        View row = toggle((locked ? "🔒 " : "") + label, tr("Долгое нажатие: ", "Long-press: ") + (locked ? tr("снять фиксацию", "unlock") : tr("зафиксировать значение", "lock value")), checked, () -> {
            if (RebekkaPrivacy.isOptionLocked(key)) toast(tr("Значение зафиксировано. Удерживайте строку для разблокировки.", "Value locked. Long-press the row to unlock."));
            else { change.run(); fill(); }
        });
        row.setOnLongClickListener(v -> { RebekkaPrivacy.setOptionLocked(key, !RebekkaPrivacy.isOptionLocked(key)); fill(); toast(tr("Фиксация изменена", "Value lock changed")); return true; });
    }

    private void startImport() {
        if (importing || importAccount >= 0 || getParentActivity() == null) return;
        final int account = currentAccount;
        final long owner = UserConfig.getInstance(account).getClientUserId();
        if (owner <= 0) { toast(tr("Сначала войдите в аккаунт", "Sign in first")); return; }
        showDialog(new AlertDialog.Builder(getParentActivity()).setTitle(tr("Импорт непроверенных записей", "Import unverified entries"))
                .setMessage(tr("Файл может содержать личный текст. Он будет прочитан из выбранного вами хранилища, но не отправлен Telegram. Все записи получат метку «Импорт», даже если файл утверждает, что это наблюдения. Выбирайте только доверенный файл своего аккаунта.", "The file may contain private text. It is read from your chosen storage, not sent to Telegram. Every record is labelled Imported even if the file claims it was observed. Select only a trusted file for your own account."))
                .setPositiveButton(tr("Выбрать файл", "Choose file"), (d, w) -> {
                    try {
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/json").addCategory(Intent.CATEGORY_OPENABLE);
                        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        importAccount = account; importOwner = owner;
                        startActivityForResult(intent, IMPORT_HISTORY);
                    } catch (Exception error) { importAccount = -1; importOwner = 0; toast(tr("Выбор файла недоступен", "File picker unavailable")); }
                }).setNegativeButton(tr("Отмена", "Cancel"), null).create());
    }

    @Override public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        super.onActivityResultFragment(requestCode, resultCode, data);
        if (requestCode != IMPORT_HISTORY) return;
        final int account = importAccount;
        final long owner = importOwner;
        importAccount = -1; importOwner = 0;
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null || account < 0 || importing || getParentActivity() == null) return;
        final Uri uri = data.getData();
        final Context application = getParentActivity().getApplicationContext();
        importing = true; fill();
        Utilities.globalQueue.postRunnable(() -> {
            byte[] bytes = null;
            try {
                if (UserConfig.getInstance(account).getClientUserId() != owner) throw new IllegalStateException("Account changed");
                try (InputStream stream = application.getContentResolver().openInputStream(uri)) {
                    if (stream == null) throw new IllegalArgumentException("Missing file");
                    ByteArrayOutputStream output = new ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = stream.read(buffer)) != -1) {
                        if (output.size() + count > RebekkaHistory.MAX_FILE_BYTES) throw new IllegalArgumentException("File too large");
                        output.write(buffer, 0, count);
                    }
                    bytes = output.toByteArray();
                    Arrays.fill(buffer, (byte) 0);
                }
                if (UserConfig.getInstance(account).getClientUserId() != owner) throw new IllegalStateException("Account changed");
                RebekkaHistory.importCurrentAccountAsync(account, bytes, (count, error) -> {
                    importing = false;
                    if (getParentActivity() == null || isFinishing()) return;
                    fill();
                    toast(error == null ? tr("Импортировано непроверенных записей: ", "Imported unverified entries: ") + count : tr("Файл отклонён: формат, аккаунт, дата или лимиты не подходят.", "File rejected: format, account, dates or limits do not match."));
                });
            } catch (Exception error) {
                AndroidUtilities.runOnUIThread(() -> { importing = false; if (getParentActivity() != null && !isFinishing()) { fill(); toast(tr("Не удалось прочитать файл (максимум 512 КиБ) или аккаунт изменился.", "Could not read file (maximum 512 KiB), or the account changed.")); } });
            } finally { if (bytes != null) Arrays.fill(bytes, (byte) 0); }
        });
    }

    private View toggle(String title, String detail, boolean checked, Runnable action) {
        LinearLayout row = baseRow(title, detail);
        Switch toggle = new Switch(context);
        toggle.setChecked(checked, false);
        toggle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(toggle, LayoutHelper.createLinear(42, 32, 10, 0, 0, 0));
        row.setOnClickListener(v -> action.run());
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) { super.onInitializeAccessibilityNodeInfo(host, info); info.setClassName("android.widget.Switch"); info.setCheckable(true); info.setChecked(checked); }
        });
        return row;
    }
    private void action(String title, String detail, Runnable action) { baseRow(title, detail).setOnClickListener(v -> action.run()); }
    private LinearLayout baseRow(String title, String detail) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(dp(16), dp(13), dp(16), dp(13));
        row.setMinimumHeight(dp(68)); row.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        LinearLayout copy = new LinearLayout(context); copy.setOrientation(LinearLayout.VERTICAL);
        copy.addView(text(title, 15, false), LayoutHelper.createLinear(-1, -2));
        copy.addView(text(detail, 11, false), LayoutHelper.createLinear(-1, -2, 0, 5, 0, 0));
        row.addView(copy, LayoutHelper.createLinear(0, -2, 1f));
        content.addView(row, LayoutHelper.createLinear(-1, -2, 0, 0, 0, 1));
        return row;
    }
    private TextView text(String value, int size, boolean heading) { TextView view = new TextView(context); view.setTypeface(org.telegram.messenger.RebekkaAppearance.getTypefaceForStyle(heading ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL)); view.setText(value); view.setTextSize(size); view.setTextColor(Theme.getColor(heading ? Theme.key_windowBackgroundWhiteBlueHeader : Theme.key_windowBackgroundWhiteBlackText)); return view; }
    private void heading(String title) { content.addView(text(title, 14, true), LayoutHelper.createLinear(-1, -2, 16, 20, 16, 10)); }
    private void note(String message) { content.addView(text(message, 12, false), LayoutHelper.createLinear(-1, -2, 16, 10, 16, 12)); }
    private static int dp(float value) { return AndroidUtilities.dp(value); }
    private void toast(String message) { if (getParentActivity() != null) Toast.makeText(getParentActivity(), message, Toast.LENGTH_LONG).show(); }
}
