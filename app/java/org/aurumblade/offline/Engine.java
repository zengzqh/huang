package org.aurumblade.offline;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** One game instance. All calls, including input, run on the GL thread. */
abstract class Engine {
    static { System.loadLibrary("aurum"); }
    static final int DRAW = 1, DOWN = 2, MOVE = 3, UP = 4;
    // Corresponds to enum Command in native/platform.h.
    static final int LOAD_MUSIC = 0, RELEASE_MUSIC = 1, PLAY_MUSIC = 2, MUSIC_PLAYING = 3,
            STOP_MUSIC = 4, LOAD_FX = 5, PLAY_FX = 6, STOP_FX = 7, VIBRATE = 8,
            FINISH = 9, OFFLINE = 10;
    private static final Charset CHINESE = Charset.forName("GBK");
    private final File files;
    private long handle;

    Engine(File files) { this.files = files; }

    private native long create(int scale);
    private native void step(long ptr, int action, int x, int y);
    private native void dispose(long ptr);

    // Implemented only in the --playtest build; the normal library has no
    // such symbols, so the panel never resolves or runs there.
    private native void coopFrame(long ptr, int role, int[] peer, int[] result);
    final void coop(int role, int[] peer, int[] result) {
        if (PLAYTEST && handle != 0) coopFrame(handle, role, peer, result);
    }

    private native boolean character(long ptr, int[] fields, boolean apply);
    final boolean character(int[] fields, boolean apply) {
        return PLAYTEST && handle != 0 && character(handle, fields, apply);
    }

    native int itemCount(int category);
    native void requestForge(long ptr, int category, int which, int value, int quantity,
                             int[] affixes, int reforge);

    private static native boolean playtestBuild();

    static final boolean PLAYTEST = isPlaytest();
    static final int SCALE = PLAYTEST ? 2 : 1;
    private static boolean isPlaytest() {
        try {
            return playtestBuild();
        } catch (UnsatisfiedLinkError e) {
            return false;  // normal build: the panel is never offered
        }
    }

    final void forge(int category, int which, int value, int quantity, int[] affixes, boolean reforge) {
        if (handle != 0) requestForge(handle, category, which, value, quantity, affixes, reforge ? 1 : 0);
    }


    final void start(int width, int height) {
        close();
        handle = create(SCALE);
        step(handle, 0, width, height);
    }

    final void send(int action, int x, int y) {
        if (handle != 0) step(handle, action, x, y);
    }

    final void close() {
        if (handle != 0) dispose(handle);
        handle = 0;
    }

    abstract InputStream openAsset(String path) throws IOException;
    abstract int[] decode(byte[] bytes) throws IOException;
    abstract Font font(int pixels);
    abstract int command(int command, int value);
    abstract void notifyUser(String text);

    private File file(String name) {
        if (name.isEmpty() || name.startsWith(".") || name.contains("/") || name.contains("\\"))
            throw new IllegalArgumentException("Invalid save name");
        return new File(files, name);
    }

    final int size(String name) {
        File f = file(name);
        return f.isFile() ? (int) f.length() : -1;
    }

    final byte[] read(String name, boolean asset) throws IOException {
        if (asset && (!name.startsWith("res/") || name.contains("..")))
            throw new IOException("Invalid resource name: " + name);
        if (!asset && size(name) < 0) return null;
        try (InputStream in = asset ? openAsset(name) : new FileInputStream(file(name))) {
            ByteArrayOutputStream result = new ByteArrayOutputStream(in.available());
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) result.write(buffer, 0, count);
            return result.toByteArray();
        }
    }

    // Replace one complete file at a time. Never truncate the existing save if
    // the app is interrupted or the device runs out of storage during a write.
    final boolean save(String name, byte[] contents) {
        File target = file(name);
        File temp = new File(files, "." + name + ".new");
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(contents);
                out.getFD().sync();
            }
            if (temp.renameTo(target)) return true;
        } catch (IOException ignored) {
            // Leave the previous file intact and notify the player below.
        }
        temp.delete();
        notifyUser("写入存档失败，请检查剩余存储空间。");
        return false;
    }

    final void popup(byte[] utf8) { notifyUser(new String(utf8, StandardCharsets.UTF_8)); }

    final byte[] utf8(byte[] raw) {
        return new String(raw, CHINESE).getBytes(StandardCharsets.UTF_8);
    }

    final int[] image(String name, byte[] bytes) throws IOException {
        return decode(name == null ? bytes : read(name, true));
    }

    // A bitmap is [width, height, ...premultiplied RGBA words]. A measurement
    // returns just [width, height]. Both paths must wrap text identically.
    abstract static class Font {
        abstract float measure(String line, int from, int to);
        abstract int ascent();
        abstract int descent();
        abstract int[] paint(List<String> lines, int color, int width, int height, int dy, int align);
    }

    final int[] label(byte[] raw, int flags, int color, int size, int width, int gap, int align) {
        String text = new String(raw, (flags & 1) != 0 ? CHINESE : StandardCharsets.UTF_8);
        Font font = font(Math.max(1, size));
        List<String> lines = new ArrayList<>();
        if (width <= 0) {
            width = (int) Math.ceil(font.measure(text, 0, text.length()));
            lines.add(text);
            align = 1;
        } else {
            int start = 0;
            for (int i = 0; i < text.length(); i++) {
                char ch = text.charAt(i);
                if (ch == '\n' || ch == '|') {
                    lines.add(text.substring(start, i));
                    start = i + 1;
                } else if (i > start && font.measure(text, start, i + 1) > width) {
                    lines.add(text.substring(start, i));
                    start = i;
                }
            }
            lines.add(text.substring(start));
        }
        if (gap < 0) gap = font.descent();
        int dy = font.ascent() + font.descent() + gap;
        int height = Math.max(1, lines.size() * dy - gap);
        if ((flags & 2) != 0) return new int[]{width, height};
        return font.paint(lines, color, Math.max(1, width), height, dy, align % 3);
    }
}
