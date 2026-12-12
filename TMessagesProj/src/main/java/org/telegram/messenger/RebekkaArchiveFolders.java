package org.telegram.messenger;

import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Device-local Archive subdivisions. Never changes Telegram filters or folder_id. */
public final class RebekkaArchiveFolders {
    public static final int ALL = 0;
    public static final int DIALOGS_TYPE_FIRST = 17;
    public static final int DIALOGS_TYPE_SECOND = 18;
    private static final int MAX_FOLDERS = 256;
    private static final int MAX_MEMBERS = 100000;

    public static final class Folder {
        public final int id;
        public final String name;
        public final Set<Long> dialogIds;

        public Folder(int id, String name, Collection<Long> ids) {
            this.id = id;
            this.name = name;
            this.dialogIds = Collections.unmodifiableSet(new HashSet<>(ids));
        }
    }

    private RebekkaArchiveFolders() { }

    public static boolean isArchiveType(int type) {
        return type == DIALOGS_TYPE_FIRST || type == DIALOGS_TYPE_SECOND;
    }

    private static SharedPreferences preferences(int account) {
        long owner = UserConfig.getInstance(account).getClientUserId();
        if (owner == 0 || !UserConfig.getInstance(account).isClientActivated()) throw new IllegalStateException("An active account is required");
        return ApplicationLoader.applicationContext.getSharedPreferences("rebekka_archive_folders_v1_" + owner, 0);
    }

    public static ArrayList<Folder> getFolders(int account) {
        // Logout notifications may arrive while the Archive view is being closed.
        try { return read(preferences(account)); }
        catch (IllegalStateException loggedOut) { return new ArrayList<>(); }
    }

    static ArrayList<Folder> read(SharedPreferences prefs) {
        ArrayList<Folder> folders = new ArrayList<>();
        HashSet<Integer> seen = new HashSet<>();
        String encodedOrder;
        try { encodedOrder = prefs.getString("order", ""); } catch (ClassCastException error) { return folders; }
        if (encodedOrder == null || encodedOrder.length() > MAX_FOLDERS * 12) return folders;
        for (String value : encodedOrder.split(",")) {
            if (folders.size() >= MAX_FOLDERS) break;
            int id;
            try { id = Integer.parseInt(value); } catch (NumberFormatException e) { continue; }
            if (id <= 0 || !seen.add(id)) continue;
            String name;
            try { name = cleanName(prefs.getString("name_" + id, "")); } catch (ClassCastException error) { continue; }
            if (name.isEmpty()) continue;
            HashSet<Long> members = new HashSet<>();
            Set<?> stored;
            try { stored = prefs.getStringSet("members_" + id, Collections.emptySet()); } catch (ClassCastException error) { stored = Collections.emptySet(); }
            if (stored != null) {
                int inspected = 0;
                for (Object storedMember : stored) {
                    if (++inspected > MAX_MEMBERS) break;
                    if (!(storedMember instanceof String)) continue;
                    String member = (String) storedMember;
                    try { long dialog = Long.parseLong(member); if (dialog != 0) members.add(dialog); }
                    catch (NumberFormatException ignored) { }
                }
            }
            folders.add(new Folder(id, name, members));
        }
        return folders;
    }

    public static Folder find(int account, int id) {
        for (Folder folder : getFolders(account)) if (folder.id == id) return folder;
        return null;
    }

    /** Returns the new local ID. Callers must ask for the folder name first. */
    public static int create(int account, String name) {
        return create(preferences(account), name);
    }

    static synchronized int create(SharedPreferences prefs, String requestedName) {
        String name = cleanName(requestedName);
        if (name.isEmpty()) throw new IllegalArgumentException("Folder name is empty");
        ArrayList<Folder> folders = read(prefs);
        if (folders.size() >= MAX_FOLDERS) throw new IllegalStateException("Too many local folders");
        int maxId;
        try { maxId = Math.max(0, prefs.getInt("last_id", 0)); } catch (ClassCastException error) { maxId = 0; }
        for (Folder folder : folders) maxId = Math.max(maxId, folder.id);
        if (maxId == Integer.MAX_VALUE) throw new IllegalStateException("Folder IDs exhausted");
        int id = maxId + 1;
        folders.add(new Folder(id, name, Collections.emptySet()));
        prefs.edit().putInt("last_id", id).putString("order", order(folders))
                .putString("name_" + id, name).putStringSet("members_" + id, new HashSet<>()).apply();
        return id;
    }

    public static boolean save(int account, int id, String name, Collection<Long> members) {
        return save(preferences(account), id, name, members);
    }

    static synchronized boolean save(SharedPreferences prefs, int id, String requestedName, Collection<Long> members) {
        String name = cleanName(requestedName);
        if (name.isEmpty()) return false;
        boolean exists = false;
        for (Folder folder : read(prefs)) if (folder.id == id) exists = true;
        if (!exists || members == null || members.size() > MAX_MEMBERS) return false;
        HashSet<String> encoded = new HashSet<>();
        for (Long member : members) if (member != null && member != 0) encoded.add(Long.toString(member));
        prefs.edit().putString("name_" + id, name).putStringSet("members_" + id, encoded).apply();
        return true;
    }

    public static void delete(int account, int id) {
        delete(preferences(account), id);
    }

    static synchronized void delete(SharedPreferences prefs, int id) {
        ArrayList<Folder> folders = read(prefs);
        folders.removeIf(folder -> folder.id == id);
        prefs.edit().putString("order", order(folders)).remove("name_" + id).remove("members_" + id).apply();
    }

    private static String order(ArrayList<Folder> folders) {
        StringBuilder result = new StringBuilder();
        for (Folder folder : folders) {
            if (result.length() > 0) result.append(',');
            result.append(folder.id);
        }
        return result.toString();
    }

    static String cleanName(String value) {
        if (value == null) return "";
        String result = value.replace('\n', ' ').replace('\r', ' ').trim();
        if (result.codePointCount(0, result.length()) > 40) result = result.substring(0, result.offsetByCodePoints(0, 40));
        return result;
    }
}
