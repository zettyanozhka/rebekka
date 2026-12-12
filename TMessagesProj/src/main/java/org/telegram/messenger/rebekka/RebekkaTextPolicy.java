package org.telegram.messenger.rebekka;

/** Display-only excessive combining-mark filter. UTF-16 offsets stay unchanged for TL entities. */
public final class RebekkaTextPolicy {
    private RebekkaTextPolicy() { }

    public static String filter(String input) {
        if (input == null || input.isEmpty()) return input;
        StringBuilder result = null;
        int run = 0;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            // Restricted to the combining blocks commonly abused for Zalgo; do not strip
            // Indic/Arabic vowel marks, variation selectors, keycaps, ZWJ or emoji sequences.
            boolean mark = c >= 0x0300 && c <= 0x036f || c >= 0x0483 && c <= 0x0489
                    || c >= 0x1ab0 && c <= 0x1aff || c >= 0x1dc0 && c <= 0x1dff
                    || c >= 0xfe20 && c <= 0xfe2f;
            if (mark) {
                if (++run > 2) {
                    if (result == null) result = new StringBuilder(input);
                    result.setCharAt(i, '\u200b');
                }
            } else {
                run = 0;
            }
        }
        return result == null ? input : result.toString();
    }

    public static long displayId(long id, boolean channel, boolean botApi) {
        if (!botApi) return id < 0 ? -id : id;
        if (id >= 0) return id;
        return channel ? -1000000000000L + id : id;
    }
}
