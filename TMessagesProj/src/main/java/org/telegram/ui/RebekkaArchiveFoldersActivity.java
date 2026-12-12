package org.telegram.ui;

import android.content.Context;
import android.text.InputFilter;
import android.view.View;
import android.view.ViewGroup;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.RebekkaArchiveFolders;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

import java.util.ArrayList;
import java.util.HashSet;

/** Native local-folder editor. Selecting chats never archives/unarchives them. */
public final class RebekkaArchiveFoldersActivity extends BaseFragment implements NotificationCenter.NotificationCenterDelegate {
    private final int localFolderId;
    private final long owner;
    private final HashSet<Long> selected = new HashSet<>();
    private final ArrayList<RebekkaArchiveFolders.Folder> folders = new ArrayList<>();
    private final ArrayList<TLRPC.Dialog> archived = new ArrayList<>();
    private String name;
    private EditTextBoldCursor nameInput;
    private RecyclerListView list;
    private Adapter adapter;

    public RebekkaArchiveFoldersActivity(int account) { this(account, 0); }

    public RebekkaArchiveFoldersActivity(int account, int folderId) {
        super();
        setCurrentAccount(account);
        localFolderId = folderId;
        owner = UserConfig.getInstance(account).getClientUserId();
        if (folderId != 0) {
            RebekkaArchiveFolders.Folder folder = RebekkaArchiveFolders.find(account, folderId);
            if (folder != null) {
                name = folder.name;
                selected.addAll(folder.dialogIds);
            }
        }
    }

    private boolean validOwner() {
        return owner != 0 && UserConfig.getInstance(currentAccount).isClientActivated()
                && UserConfig.getInstance(currentAccount).getClientUserId() == owner;
    }

    private static String tr(String ru, String en) {
        String language = LocaleController.getInstance().getCurrentLocale().getLanguage();
        return "ru".equals(language) || "uk".equals(language) || "be".equals(language) ? ru : en;
    }

    public static String title() { return tr("Папки архива", "Archive folders"); }

    @Override public boolean onFragmentCreate() {
        if (!validOwner() || localFolderId != 0 && name == null) return false;
        getNotificationCenter().addObserver(this, NotificationCenter.dialogsNeedReload);
        return super.onFragmentCreate();
    }

    @Override public void onFragmentDestroy() {
        getNotificationCenter().removeObserver(this, NotificationCenter.dialogsNeedReload);
        super.onFragmentDestroy();
    }

    @Override public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle(title());
        actionBar.setSubtitle(tr("На этом устройстве", "On this device"));
        actionBar.setAllowOverlayTitle(true);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) {
                if (id == -1) finishFragment();
                else if (id == 1 && validOwner()) {
                    if (RebekkaArchiveFolders.save(currentAccount, localFolderId, nameInput.getText().toString(), selected)) finishFragment();
                    else nameInput.setError(tr("Укажите название папки", "Enter a folder name"));
                }
                else if (id == 2) confirmDelete();
            }
        });
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray, resourceProvider));
        fragmentView = layout;
        if (localFolderId != 0) {
            actionBar.createMenu().addItem(2, R.drawable.msg_delete).setContentDescription(LocaleController.getString(R.string.Delete));
            actionBar.createMenu().addItem(1, R.drawable.ic_ab_done).setContentDescription(LocaleController.getString(R.string.Save));
            nameInput = createNameInput(context, name);
            nameInput.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite, resourceProvider));
            nameInput.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(12), AndroidUtilities.dp(20), AndroidUtilities.dp(12));
            layout.addView(nameInput, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 56));
        }
        list = new RecyclerListView(context);
        list.setLayoutManager(new LinearLayoutManager(context));
        list.setAdapter(adapter = new Adapter());
        layout.addView(list, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 0, 1f));
        list.setOnItemClickListener((view, position) -> {
            if (!validOwner()) { finishFragment(); return; }
            if (localFolderId == 0) {
                if (position == 0) askName();
                else if (position <= folders.size()) presentFragment(new RebekkaArchiveFoldersActivity(currentAccount, folders.get(position - 1).id));
            } else if (position < archived.size()) {
                long id = archived.get(position).id;
                if (!selected.add(id)) selected.remove(id);
                ((TextCheckCell) view).setChecked(selected.contains(id));
            }
        });
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(RecyclerView view, int dx, int dy) {
                if (localFolderId == 0) return;
                LinearLayoutManager manager = (LinearLayoutManager) list.getLayoutManager();
                if (manager.findLastVisibleItemPosition() >= archived.size() - 10) loadMore();
            }
        });
        refresh();
        if (localFolderId != 0) loadMore();
        return fragmentView;
    }

    private EditTextBoldCursor createNameInput(Context context, String text) {
        EditTextBoldCursor input = new EditTextBoldCursor(context);
        input.setTextSize(18);
        input.setTypeface(AndroidUtilities.getTypeface("fonts/rregular.ttf"));
        input.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourceProvider));
        input.setHintTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteHintText, resourceProvider));
        input.setHint(tr("Название папки", "Folder name"));
        input.setSingleLine(true);
        input.setGravity(Gravity.CENTER_VERTICAL | (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT));
        input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(80)});
        input.setText(text == null ? "" : text);
        return input;
    }

    private void askName() {
        if (!validOwner() || getParentActivity() == null) return;
        EditTextBoldCursor input = createNameInput(getContext(), "");
        FrameLayout container = new FrameLayout(getContext());
        container.addView(input, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 48, 0, 24, 0, 24, 0));
        AlertDialog dialog = new AlertDialog.Builder(getParentActivity(), resourceProvider)
                .setTitle(tr("Новая папка архива", "New archive folder")).setView(container)
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .setPositiveButton(LocaleController.getString(R.string.Create), (d, which) -> {
                    if (!validOwner() || input.getText().toString().trim().isEmpty()) return;
                    try {
                        int id = RebekkaArchiveFolders.create(currentAccount, input.getText().toString());
                        refresh();
                        presentFragment(new RebekkaArchiveFoldersActivity(currentAccount, id));
                    } catch (IllegalArgumentException | IllegalStateException error) {
                        showDialog(new AlertDialog.Builder(getParentActivity(), resourceProvider)
                                .setMessage(tr("Не удалось создать папку", "Could not create folder"))
                                .setPositiveButton(LocaleController.getString(R.string.OK), null).create());
                    }
                }).create();
        showDialog(dialog);
        input.requestFocus();
        AndroidUtilities.showKeyboard(input);
    }

    private void confirmDelete() {
        if (!validOwner() || getParentActivity() == null) return;
        showDialog(new AlertDialog.Builder(getParentActivity(), resourceProvider)
                .setTitle(tr("Удалить папку?", "Delete folder?"))
                .setMessage(tr("Чаты останутся в архиве. Удалится только эта папка на устройстве.", "Chats stay archived. Only this device-local folder will be removed."))
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .setPositiveButton(LocaleController.getString(R.string.Delete), (d, which) -> {
                    if (validOwner()) RebekkaArchiveFolders.delete(currentAccount, localFolderId);
                    finishFragment();
                }).create());
    }

    private void loadMore() {
        if (!validOwner() || getMessagesController().isLoadingDialogs(1)) return;
        boolean cache = !getMessagesController().isDialogsEndReached(1);
        if (cache || !getMessagesController().isServerDialogsEndReached(1)) getMessagesController().loadDialogs(1, -1, 100, cache);
    }

    private void refresh() {
        if (!validOwner()) return;
        folders.clear();
        folders.addAll(RebekkaArchiveFolders.getFolders(currentAccount));
        archived.clear();
        for (TLRPC.Dialog dialog : getMessagesController().getDialogs(1)) {
            if (dialog != null && dialog.folder_id == 1 && !(dialog instanceof TLRPC.TL_dialogFolder)) archived.add(dialog);
        }
        if (adapter != null) adapter.notifyDataSetChanged();
        // A short cached first page may not fill the viewport and never emit a
        // downward scroll. Continue cache/server pagination in that case too.
        if (localFolderId != 0 && list != null) list.post(() -> {
            if (validOwner() && !list.canScrollVertically(1)) loadMore();
        });
    }

    @Override public void onResume() {
        super.onResume();
        if (!validOwner()) { finishFragment(); return; }
        refresh();
    }
    @Override public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.dialogsNeedReload && account == currentAccount) refresh();
    }

    private final class Adapter extends RecyclerListView.SelectionAdapter {
        @Override public boolean isEnabled(RecyclerView.ViewHolder holder) { return true; }
        @Override public int getItemCount() { return localFolderId == 0 ? folders.size() + 1 : archived.size(); }
        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
            View cell = localFolderId == 0 ? new TextCell(parent.getContext(), 23, false, false, resourceProvider) : new TextCheckCell(parent.getContext(), resourceProvider);
            cell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite, resourceProvider));
            return new RecyclerListView.Holder(cell);
        }
        @Override public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            if (localFolderId == 0) {
                String title = position == 0 ? tr("Создать папку", "Create folder") : folders.get(position - 1).name;
                ((TextCell) holder.itemView).setText(title, position < folders.size());
            } else {
                TLRPC.Dialog dialog = archived.get(position);
                ((TextCheckCell) holder.itemView).setTextAndCheck(DialogObject.getName(currentAccount, dialog.id), selected.contains(dialog.id), position < archived.size() - 1);
            }
        }
    }
}
