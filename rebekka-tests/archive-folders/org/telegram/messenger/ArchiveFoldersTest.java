package org.telegram.messenger;

import android.content.Context.MemoryPreferences;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;

/** Executes the actual production store against isolated in-memory Android stubs. */
public final class ArchiveFoldersTest {
    private static int assertions;
    private static void check(boolean condition, String label) {
        assertions++;
        if (!condition) throw new AssertionError(label);
    }
    private static void illegal(Runnable runnable, String label) {
        try { runnable.run(); throw new AssertionError(label); }
        catch (IllegalArgumentException | IllegalStateException expected) { assertions++; }
    }
    private static RebekkaArchiveFolders.Folder only(MemoryPreferences prefs) {
        ArrayList<RebekkaArchiveFolders.Folder> folders = RebekkaArchiveFolders.read(prefs);
        check(folders.size() == 1, "one folder");
        return folders.get(0);
    }
    private static void owner(int account, long id, boolean active) {
        UserConfig.getInstance(account).owner = id;
        UserConfig.getInstance(account).activated = active;
    }
    public static void main(String[] args) {
        MemoryPreferences prefs = new MemoryPreferences();
        prefs.values.put("ordinary_telegram_filter", "untouched");
        check(RebekkaArchiveFolders.read(prefs).isEmpty(), "empty store");
        int id = RebekkaArchiveFolders.create(prefs, "  Работа\nи учёба  ");
        check(id > 0, "positive independent ID");
        check(only(prefs).name.equals("Работа и учёба"), "normalized name");
        HashSet<Long> members = new HashSet<>(Arrays.asList(123L, -987L, Long.MIN_VALUE, Long.MAX_VALUE, 0L, null));
        check(RebekkaArchiveFolders.save(prefs, id, "Новая", members), "save rename and membership");
        RebekkaArchiveFolders.Folder folder = only(prefs);
        check(folder.dialogIds.equals(new HashSet<>(Arrays.asList(123L, -987L, Long.MIN_VALUE, Long.MAX_VALUE))), "full signed dialog IDs, not zero/null");
        members.clear();
        check(folder.dialogIds.size() == 4 && only(prefs).dialogIds.size() == 4, "input copied");
        try { folder.dialogIds.add(77L); throw new AssertionError("mutable folder"); }
        catch (UnsupportedOperationException expected) { assertions++; }
        check(!RebekkaArchiveFolders.save(prefs, id, " ", Collections.emptySet()), "empty rename rejected");
        check(!RebekkaArchiveFolders.save(prefs, id + 99, "Absent", Collections.emptySet()), "missing folder not resurrected");
        check(!RebekkaArchiveFolders.save(prefs, id, "Name", null), "null membership rejected");
        RebekkaArchiveFolders.delete(prefs, id);
        check(RebekkaArchiveFolders.read(prefs).isEmpty(), "delete metadata only");
        check(!prefs.values.containsKey("name_" + id) && !prefs.values.containsKey("members_" + id), "metadata removed");
        check(prefs.values.get("ordinary_telegram_filter").equals("untouched"), "unrelated data preserved");
        check(RebekkaArchiveFolders.create(prefs, "Second") > id, "deleted ID not reused");
        illegal(() -> RebekkaArchiveFolders.create(prefs, "\r\n"), "blank create");
        check(RebekkaArchiveFolders.cleanName(null).isEmpty(), "null name");
        String emoji = new String(Character.toChars(0x1f600));
        String longName = String.join("", Collections.nCopies(45, emoji));
        String clipped = RebekkaArchiveFolders.cleanName(longName);
        check(clipped.codePointCount(0, clipped.length()) == 40 && clipped.length() == 80, "unicode clipping without split surrogate");

        MemoryPreferences corrupt = new MemoryPreferences();
        corrupt.values.put("order", 77);
        check(RebekkaArchiveFolders.read(corrupt).isEmpty(), "wrong order type");
        corrupt.values.put("order", "-1,0,nope,1,1,2,3");
        corrupt.values.put("name_1", "Good");
        corrupt.values.put("name_2", 42);
        corrupt.values.put("name_3", "Bad members");
        corrupt.values.put("members_1", new HashSet<>(Arrays.asList("123", "-456", "0", "invalid", "9223372036854775808", 44, null)));
        corrupt.values.put("members_3", "wrong type");
        ArrayList<RebekkaArchiveFolders.Folder> recovered = RebekkaArchiveFolders.read(corrupt);
        check(recovered.size() == 2, "bad IDs/name types skipped and duplicates removed");
        check(recovered.get(0).dialogIds.equals(new HashSet<>(Arrays.asList(123L, -456L))), "bad members skipped");
        check(recovered.get(1).dialogIds.isEmpty(), "wrong membership type recovered");
        corrupt.values.put("last_id", "bad");
        check(RebekkaArchiveFolders.create(corrupt, "Recovered") == 4, "wrong sequence type recovered without ID collision");
        corrupt.values.put("last_id", Integer.MAX_VALUE);
        illegal(() -> RebekkaArchiveFolders.create(corrupt, "Overflow"), "sequence overflow bounded");

        MemoryPreferences bounded = new MemoryPreferences();
        for (int i = 0; i < 256; ++i) RebekkaArchiveFolders.create(bounded, "Folder " + i);
        check(RebekkaArchiveFolders.read(bounded).size() == 256, "folder bound inclusive");
        illegal(() -> RebekkaArchiveFolders.create(bounded, "Excess"), "folder bound rejects excess");
        bounded.values.put("order", String.join("", Collections.nCopies(3073, "1")));
        check(RebekkaArchiveFolders.read(bounded).isEmpty(), "corrupt huge order bounded");
        HashSet<Long> excessive = new HashSet<>();
        for (long i = 1; i <= 100001; ++i) excessive.add(i);
        check(!RebekkaArchiveFolders.save(prefs, id + 1, "Limit", excessive), "membership bound");

        owner(0, 101, true);
        owner(1, 202, true);
        int first = RebekkaArchiveFolders.create(0, "Owner 101");
        RebekkaArchiveFolders.create(1, "Owner 202");
        check(RebekkaArchiveFolders.getFolders(0).get(0).name.equals("Owner 101"), "first account isolated");
        check(RebekkaArchiveFolders.getFolders(1).get(0).name.equals("Owner 202"), "second account isolated");
        owner(2, 101, true);
        check(RebekkaArchiveFolders.find(2, first).name.equals("Owner 101"), "same owner follows slot changes");
        owner(0, 202, true);
        check(RebekkaArchiveFolders.getFolders(0).get(0).name.equals("Owner 202"), "slot reuse does not leak owner folders");
        owner(0, 202, false);
        check(RebekkaArchiveFolders.getFolders(0).isEmpty(), "inactive read empty");
        illegal(() -> RebekkaArchiveFolders.create(0, "Logged out"), "inactive write forbidden");
        owner(0, 0, true);
        check(RebekkaArchiveFolders.getFolders(0).isEmpty(), "zero owner read empty");
        illegal(() -> RebekkaArchiveFolders.delete(0, first), "zero owner mutation forbidden");
        check(ApplicationLoader.applicationContext.stores.size() == 2, "only two owner namespaces, no anonymous preference file");
        for (int type = 0; type <= 16; ++type) check(!RebekkaArchiveFolders.isArchiveType(type), "native dialog type untouched " + type);
        check(RebekkaArchiveFolders.isArchiveType(17) && RebekkaArchiveFolders.isArchiveType(18), "dedicated two-page archive types");
        System.out.println("ArchiveFolders: " + assertions + " assertions PASS (production store, synthetic data only)");
    }
}
