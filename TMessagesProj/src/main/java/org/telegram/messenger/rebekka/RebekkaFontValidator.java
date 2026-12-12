package org.telegram.messenger.rebekka;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.HashMap;
import java.util.Map;

/** Bounded SFNT directory validation before Android's font parser is invoked.
 * Android may silently return the default face for malformed files, so accepting
 * createFromFile() alone is not sufficient validation. No font code is executed. */
public final class RebekkaFontValidator {
    private RebekkaFontValidator() {}

    public static void validate(File file) throws IOException {
        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            long size = input.length();
            if (size < 28 || size > 5L * 1024 * 1024) fail();
            int signature = input.readInt();
            if (signature != 0x00010000 && signature != 0x4f54544f && signature != 0x74727565) fail();
            int count = input.readUnsignedShort();
            if (count < 5 || count > 256 || 12L + count * 16L > size) fail();
            input.skipBytes(6);
            long directoryEnd = 12L + count * 16L;
            Map<Integer, long[]> tables = new HashMap<>();
            for (int i = 0; i < count; i++) {
                int tag = input.readInt();
                input.readInt(); // checksum; bounded structure is checked here, rasterization by Android.
                long offset = input.readInt() & 0xffffffffL;
                long length = input.readInt() & 0xffffffffL;
                if (tables.containsKey(tag) || offset < directoryEnd || offset > size
                        || length > size - offset) fail();
                tables.put(tag, new long[]{offset, length});
            }
            long[] head = required(tables, 0x68656164, 54); // head
            required(tables, 0x68686561, 36); // hhea
            required(tables, 0x686d7478, 4);  // hmtx
            required(tables, 0x6e616d65, 6);  // name
            long[] maxp = required(tables, 0x6d617870, 6);
            long[] cmap = required(tables, 0x636d6170, 12);
            if (!tables.containsKey(0x43464620) && !tables.containsKey(0x43464632)) {
                required(tables, 0x676c7966, 1); // TrueType glyf or CFF/CFF2 outlines
                required(tables, 0x6c6f6361, 4);
            }
            input.seek(head[0] + 12);
            if (input.readInt() != 0x5f0f3cf5) fail();
            input.seek(head[0] + 18);
            int units = input.readUnsignedShort();
            if (units < 16 || units > 16384) fail();
            input.seek(maxp[0] + 4);
            if (input.readUnsignedShort() == 0) fail();
            input.seek(cmap[0]);
            if (input.readUnsignedShort() != 0) fail();
            int subtableCount = input.readUnsignedShort();
            if (subtableCount < 1 || subtableCount > 128 || 4L + subtableCount * 8L > cmap[1]) fail();
            for (int i = 0; i < subtableCount; i++) {
                input.readInt(); // platform and encoding
                long offset = input.readInt() & 0xffffffffL;
                if (offset < 4L + subtableCount * 8L || offset > cmap[1] - 2) fail();
            }
        }
    }

    private static long[] required(Map<Integer, long[]> tables, int tag, int minimum) throws IOException {
        long[] table = tables.get(tag);
        if (table == null || table[1] < minimum) fail();
        return table;
    }

    private static void fail() throws IOException { throw new IOException("Файл шрифта повреждён или не поддерживается"); }
}
