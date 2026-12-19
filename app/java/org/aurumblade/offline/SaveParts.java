package org.aurumblade.offline;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.zip.*;

/** File groups for the bundled Chinese 1.0.0 save format. Run on the GL thread. */
final class SaveParts {
    static final String[] LABELS = {"角色槽 1", "角色槽 2", "角色槽 3", "共享仓库", "钻石钱包", "游戏设置"};
    private static final String[][] GROUPS = {{"save0"}, {"save1"}, {"save2"}, {"shareData"},
            {"shareGData", "tempdata", "bladex.png"}, {"option", "joypadData"}};
    private static final String[] NAMES = {"save0", "save1", "save2", "shareData", "shareGData",
            "tempdata", "bladex.png", "option", "joypadData", "list"};
    private static final int[] SIZE = {18840, 18840, 18840, 4555, 8, 256, 24, 18, 116, 148};
    private final Map<String, byte[]> files = new LinkedHashMap<>();

    static byte[] limited(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = input.read(buf)) != -1) {
            if (out.size() + n > limit) throw new IOException("数据过大");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    static SaveParts local(File dir) throws IOException {
        SaveParts parts = new SaveParts();
        for (int i = 0; i < NAMES.length; i++) {
            File file = new File(dir, NAMES[i]);
            if (file.isFile() && file.length() == SIZE[i]) parts.files.put(NAMES[i], Files.readAllBytes(file.toPath()));
        }
        return parts;
    }

    static SaveParts unpack(byte[] bytes) throws IOException {
        SaveParts parts = new SaveParts();
        // Both previous and current app backups are ordinary ZIPs without
        // comments. ZipInputStream alone accepts a truncated directory.
        int end = bytes.length - 22;
        if (end < 0 || little(bytes).getInt(end) != 0x06054b50) throw new IOException("备份不完整");
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                int idx = Arrays.asList(NAMES).indexOf(name);
                if (idx < 0 || parts.files.containsKey(name)) throw new IOException("未知或重复文件");
                byte[] data = limited(zip, SIZE[idx]);
                if (data.length != SIZE[idx]) throw new IOException("存档格式不匹配");
                parts.files.put(name, data);
            }
        }
        if (parts.files.size() != little(bytes).getShort(end + 10) || parts.available() == 0) throw new IOException("备份不完整");
        return parts;
    }

    int available() {
        int mask = 0;
        for (int i = 0; i < GROUPS.length; i++) {
            if (!files.keySet().containsAll(Arrays.asList(GROUPS[i])) && !(i == 5 && files.containsKey("option"))) continue;
            if (i < 3) {
                if (!files.containsKey("list")) continue;
                ByteBuffer index = little(files.get("list"));
                int map = index.getShort(i * 5 + 3), level = index.getShort(i * 5) - 13;
                int heroId = index.get(i * 5 + 2);
                if (map < 0 || map >= 278 || level < 1 || level > 200 || heroId < 0 || heroId >= 3) continue;
            }
            mask |= 1 << i;
        }
        return mask;
    }

    private static ByteBuffer little(byte[] data) { return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN); }

    // saveList/loadList store four separate three-element arrays, not three
    // consecutive records. Keep the encoded zeroes expected by loadList.
    private static byte[] blankIndex() {
        ByteBuffer index = little(new byte[148]);
        for (int i = 0; i < 3; i++) {
            index.putShort(i * 5, (short)13).putShort(i * 5 + 3, (short)-1);
            index.position(99 + 16 * i);
            index.putInt(0xc99).putInt(0x1b0).putInt(0x144).putInt(0x52c);
        }
        return index.array();
    }

    private Map<String, byte[]> select(int mask, byte[] localIndex) throws IOException {
        if (mask == 0 || (available() & mask) != mask) throw new IOException("所选内容不可用");
        Map<String, byte[]> selected = new LinkedHashMap<>();
        for (int i = 0; i < GROUPS.length; i++) if ((mask & (1 << i)) != 0) {
            for (String name : GROUPS[i]) if (files.containsKey(name)) selected.put(name, files.get(name));
        }
        if ((mask & 7) != 0) {
            byte[] from = files.get("list"), to = localIndex == null ? blankIndex() : localIndex.clone();
            for (int i = 0; i < 3; i++) if ((mask & (1 << i)) != 0) {
                copy(from, to, i * 5, 5);
                copy(from, to, 15 + i * 20, 20);
                copy(from, to, 75 + i * 8, 8);
                copy(from, to, 99 + i * 16, 16);
            }
            if (localIndex == null || (mask & 7) == 7) {
                int last = from[147] & 255;
                to[147] = (byte)(last < 3 && (mask & (1 << last)) != 0 ? last : Integer.numberOfTrailingZeros(mask));
            }
            selected.put("list", to);
        }
        return selected;
    }

    private static void copy(byte[] src, byte[] dst, int at, int n) { System.arraycopy(src, at, dst, at, n); }

    byte[] pack(int mask) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, byte[]> e : select(mask, null).entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    // Stage every selected file before publishing the journal. If interrupted,
    // finish the same transaction before letting the game read any save.
    void restore(File dir, int mask) throws IOException {
        recover(dir);
        byte[] index = local(dir).files.get("list");
        if (index == null && new File(dir, "list").exists() && (mask & 7) != 0) throw new IOException("本地索引异常");
        Map<String, byte[]> changes = select(mask, index);
        File pending = new File(dir, ".restore");
        for (String name : NAMES) {
            File staged = new File(dir, ".restore-" + name);
            if (changes.containsKey(name)) write(staged, changes.get(name));
            else Files.deleteIfExists(staged.toPath());
        }
        write(pending, new byte[]{1});
        recover(dir);
    }

    private static void write(File file, byte[] data) throws IOException {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(data);
            out.getFD().sync();
        }
    }

    static void recover(File dir) throws IOException {
        File pending = new File(dir, ".restore");
        if (!pending.exists()) return;
        for (String name : NAMES) {
            File staged = new File(dir, ".restore-" + name);
            if (staged.exists()) Files.move(staged.toPath(), new File(dir, name).toPath(), StandardCopyOption.ATOMIC_MOVE);
        }
        Files.delete(pending.toPath());
    }
}
