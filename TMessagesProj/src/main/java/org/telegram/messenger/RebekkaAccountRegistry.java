package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.messenger.rebekka.AccountSlotRegistry;
import org.telegram.tgnet.ConnectionsManager;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.TreeSet;
import java.util.function.IntPredicate;

/** Account migration gate: never expose extended slots to a fixed-slot native library. */
public final class RebekkaAccountRegistry {
    // Paired with the sparse native135 inventory; fixed-slot libraries still fail closed.
    public static final boolean DYNAMIC_ACCOUNTS_ENABLED = true;
    private static final int[] LEGACY_SLOTS = {0, 1, 2, 3};
    private static final HashSet<Integer> loginReservations = new HashSet<>();
    private static final HashSet<Integer> retiredThisProcess = new HashSet<>();
    private static AccountSlotRegistry registry;
    private static int[] recoverySlots;

    private RebekkaAccountRegistry() {}

    public static boolean isDynamicEnabled() {
        return DYNAMIC_ACCOUNTS_ENABLED && ApplicationLoader.applicationContext != null
                && ConnectionsManager.supportsDynamicAccountSlots();
    }

    private static synchronized AccountSlotRegistry registry() {
        if (registry != null || recoverySlots != null) return registry;
        Context context = ApplicationLoader.applicationContext;
        if (context == null) throw new IllegalStateException("account context unavailable");
        try {
            SharedPreferences preferences = context.getSharedPreferences("rebekka_account_slots_v1", Context.MODE_PRIVATE);
            String saved = preferences.getString("slots", "0,1,2,3");
            String[] fields = saved.split(",", -1);
            int[] slots = new int[fields.length];
            for (int i = 0; i < fields.length; i++) {
                if (!fields[i].matches("0|[1-9][0-9]{0,9}"))
                    throw new IllegalStateException("invalid account registry");
                slots[i] = Integer.parseInt(fields[i]);
            }
            for (int legacy : LEGACY_SLOTS) {
                boolean found = false;
                for (int slot : slots) if (legacy == slot) { found = true; break; }
                if (!found) throw new IllegalStateException("legacy account registry missing");
            }
            for (int existing : existingSessionSlots()) {
                boolean found = false;
                for (int slot : slots) if (existing == slot) { found = true; break; }
                if (!found) throw new IllegalStateException("session slot absent from account registry");
            }
            registry = new AccountSlotRegistry(slots, preferences.getInt("next", 4), (candidate, next) -> {
                StringBuilder encoded = new StringBuilder();
                for (int slot : candidate) {
                    if (encoded.length() > 0) encoded.append(',');
                    encoded.append(slot);
                }
                return preferences.edit().putString("slots", encoded.toString()).putInt("next", next).commit();
            });
        } catch (RuntimeException malformed) {
            // Do not repair/overwrite metadata or session files in a crash-recovery path.
            // Existing numbered session locations stay addressable; all new logins fail closed.
            recoverySlots = existingSessionSlots();
            FileLog.e("Account slot metadata unavailable; preserving sessions and disabling new account allocation");
        }
        return registry;
    }

    private static int[] existingSessionSlots() {
        TreeSet<Integer> found = new TreeSet<>();
        for (int legacy : LEGACY_SLOTS) found.add(legacy);
        File files = ApplicationLoader.getFilesDirFixed();
        collectSessionSlots(found, files, "account", "", true);
        if (files != null) collectSessionSlots(found, new File(files.getParentFile(), "shared_prefs"),
                "userconfig", ".xml", false);
        int[] result = new int[found.size()];
        int i = 0;
        for (int slot : found) result[i++] = slot;
        return result;
    }

    private static void collectSessionSlots(TreeSet<Integer> found, File directory, String prefix,
                                            String suffix, boolean directories) {
        if (directory == null) return;
        File[] children = directory.listFiles();
        if (children == null) return;
        for (File child : children) {
            String name = child.getName();
            if (directories != child.isDirectory() || !name.startsWith(prefix) || !name.endsWith(suffix)) continue;
            String number = name.substring(prefix.length(), name.length() - suffix.length());
            if (!number.matches("0|[1-9][0-9]{0,9}")) continue;
            try {
                int slot = Integer.parseInt(number);
                if (slot != Integer.MAX_VALUE) found.add(slot);
            } catch (NumberFormatException ignored) { }
        }
    }

    public static synchronized int[] slots() {
        if (!isDynamicEnabled()) return LEGACY_SLOTS.clone();
        AccountSlotRegistry current = registry();
        return current != null ? current.snapshot() : recoverySlots.clone();
    }

    public static synchronized boolean contains(int account) {
        if (account < 0 || account == Integer.MAX_VALUE) return false;
        if (!isDynamicEnabled()) return account < LEGACY_SLOTS.length;
        AccountSlotRegistry current = registry();
        if (current != null) return current.contains(account);
        for (int slot : recoverySlots) if (slot == account) return true;
        return false;
    }

    public static boolean contains(long account) {
        return account >= 0 && account < Integer.MAX_VALUE && contains((int) account);
    }

    public static void requireKnownSlot(int account) {
        if (!contains(account)) throw new IllegalArgumentException("unknown account slot");
    }

    /** Global work visits activated slots only; legacy mode preserves its existing behavior. */
    public static int[] iterationSlots() {
        if (!isDynamicEnabled()) return LEGACY_SLOTS.clone();
        ArrayList<Integer> active = new ArrayList<>();
        for (int slot : slots()) if (UserConfig.getInstance(slot).isClientActivated()) active.add(slot);
        int[] result = new int[active.size()];
        for (int i = 0; i < result.length; i++) result[i] = active.get(i);
        return result;
    }

    public static int allocateLoginSlot() {
        synchronized (RebekkaAccountRegistry.class) {
            if (isDynamicEnabled() && registry() == null) return -1;
        }
        for (int slot : slots()) {
            synchronized (RebekkaAccountRegistry.class) {
                if (retiredThisProcess.contains(slot) || loginReservations.contains(slot)) continue;
                loginReservations.add(slot);
            }
            // UserConfig construction enters AccountInstance -> requireKnownSlot. Never
            // hold the registry monitor while entering UserConfig's class/instance locks.
            boolean available = false;
            try {
                available = !UserConfig.getInstance(slot).isClientActivated();
                if (available) return slot;
            } finally {
                if (!available) synchronized (RebekkaAccountRegistry.class) { loginReservations.remove(slot); }
            }
        }
        synchronized (RebekkaAccountRegistry.class) {
            if (!isDynamicEnabled()) return -1;
            try {
                int slot = registry().allocate();
                loginReservations.add(slot);
                return slot;
            } catch (RuntimeException failedCommit) {
                FileLog.e("Cannot reserve a new account slot; existing sessions unchanged");
                return -1;
            }
        }
    }

    /** Release the reservation even if navigation rejects or throws before showing login. */
    public static boolean startLogin(IntPredicate presenter) {
        if (presenter == null) throw new IllegalArgumentException("login presenter");
        int slot = allocateLoginSlot();
        if (slot < 0) return false;
        boolean presented = false;
        try {
            presented = presenter.test(slot);
            return presented;
        } finally {
            if (!presented) finishLogin(slot, false);
        }
    }

    public static synchronized void finishLogin(int slot, boolean activated) {
        loginReservations.remove(slot);
        // A cancelled attempt can still have outstanding native callbacks. Do not
        // recycle its identity within this process or erase its auth/config files.
        if (!activated && isDynamicEnabled()) retiredThisProcess.add(slot);
    }

    public static synchronized void retired(int slot) {
        if (isDynamicEnabled()) retiredThisProcess.add(slot);
    }
}
