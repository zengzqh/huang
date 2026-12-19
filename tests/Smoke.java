package org.aurumblade.offline;

import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import javax.imageio.ImageIO;

/** Use the very same native code, JNI and game data with a desktop GLES1 pbuffer. */
public class Smoke extends Engine {
    static final int WIDTH = Integer.getInteger("width", 480), HEIGHT = 320;
    static native boolean setup(int w, int h);
    static native int[] rgb(int w, int h);
    static native int glError();
    final File assets;
    final File output;
    final java.awt.Font base;
    int frame;
    boolean music;
    boolean verbose = Boolean.getBoolean("verbose");

    Smoke(File assets, File output) throws Exception {
        super(new File(output, "files"));
        this.assets = assets;
        this.output = output;
        new File(output, "files").mkdirs();
        base = System.getenv("TEST_FONT") != null ? java.awt.Font.createFont(0, new File(System.getenv("TEST_FONT")))
                : new java.awt.Font("SansSerif", 0, 12);
    }
    @Override InputStream openAsset(String path) throws IOException {
        if (verbose) System.err.println("asset " + path);
        return new FileInputStream(new File(assets, path));
    }
    @Override int command(int cmd, int value) {
        if (verbose) System.err.println("command " + cmd + ": " + value);
        if (cmd == PLAY_MUSIC) music = true;
        if (cmd == STOP_MUSIC || cmd == RELEASE_MUSIC) music = false;
        return cmd == MUSIC_PLAYING && music ? 1 : 0;
    }
    @Override void notifyUser(String s) { System.err.println("notice: " + s); }

    static int[] pixels(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight();
        int[] out = new int[2 + w * h];
        out[0] = w; out[1] = h;
        img.getRGB(0, 0, w, h, out, 2, w);
        for (int i = 2; i < out.length; ++i) {
            int argb = out[i], a = argb >>> 24;
            int r = ((argb >>> 16 & 255) * a + 127) / 255;
            int g = ((argb >>> 8 & 255) * a + 127) / 255;
            int b = ((argb & 255) * a + 127) / 255;
            out[i] = (a << 24) | (b << 16) | (g << 8) | r;
        }
        return out;
    }
    @Override int[] decode(byte[] bytes) throws IOException {
        return pixels(ImageIO.read(new ByteArrayInputStream(bytes)));
    }
    @Override Font font(int px) {
        java.awt.Font f = base.deriveFont((float)px);
        Graphics2D ctx = new BufferedImage(1, 1, 2).createGraphics();
        FontMetrics fm = ctx.getFontMetrics(f);
        ctx.dispose();
        return new Font() {
            int ascent() { return (int)(px * .93f); }
            int descent() { return (int)(px * .25f); }
            float measure(String line, int from, int to) { return fm.stringWidth(line.substring(from, to)); }
            int[] paint(List<String> lines, int color, int w, int h, int dy, int align) {
                if (verbose) System.err.println("text("+px+"): " + lines);
                BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = image.createGraphics();
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setFont(f);
                g.setColor(new Color(color, true));
                int y = ascent();
                for (String line : lines) {
                    g.drawString(line, (w - fm.stringWidth(line)) * align / 2, y);
                    y += dy;
                }
                g.dispose();
                return pixels(image);
            }
        };
    }
    void snapshot(String name) throws Exception {
        int w = WIDTH * SCALE, h = HEIGHT * SCALE;
        int[] pixels = rgb(w, h);
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        int seen = 0;
        for (int i = 0; i < pixels.length; ++i) {
            int p = pixels[i];
            if ((p & 0xffffff) != 0) seen++;
            out.setRGB(i % w, h - 1 - i / w, ((p & 255) << 16) | (p & 0xff00) | ((p >>> 16) & 255));
        }
        ImageIO.write(out, "png", new File(output, name + ".png"));
        System.out.println("frame " + frame + " " + name + ": " + seen + " non-black pixels");
    }
    private int controls = -1;
    private boolean title, room;
    private final int[] companion = new int[7];
    void draw(int count) {
        for (int i = 0; i < count; ++i) {
            ++frame;
            send(DRAW, 0, 0);
            if (PLAYTEST) {
                coop(controls, companion);
                if (companion[0] == 1) title = true;
                if (controls >= 0 && companion[1] > 0 && !room) {
                    if (!title) throw new AssertionError("Missing mode selection");
                    room = true;
                    System.out.println("room: slot " + companion[1]);
                }
            }
            int err = glError();
            if (err != 0) throw new AssertionError("Frame " + frame + ": GL error 0x" + Integer.toHexString(err));
        }
    }
    void run(String token) throws Exception {
        if (token.startsWith("pad")) { controls = Integer.parseInt(token.substring(3)); }
        else if (token.equals("companionMove")) {
            if (!PLAYTEST) return;
            controls = 0;
            draw(3);
            int x = companion[2];
            controls = 2;
            draw(4);
            if (!room || companion[2] <= x) throw new AssertionError("2P cannot move");
            controls = -1;
        } else if (token.equals("mod")) {
            if (!PLAYTEST) return;
            int[] stats = new int[7];
            if (!character(stats, false)) throw new AssertionError("Character not loaded");
            System.out.println("frame stats: " + Arrays.toString(stats));
            stats[0] = 123;
            stats[1] = 12;
            stats[2] = 42;
            stats[3] = 98765;
            stats[4] = 300;
            if (!character(stats, true)) throw new AssertionError("MOD edit rejected");
            draw(2);
            int[] updated = new int[7];
            if (!character(updated, false) || !Arrays.equals(stats, updated))
                throw new AssertionError("MOD mismatch " + Arrays.toString(updated));
        } else if (token.startsWith("@")) snapshot(token.substring(1));
        else if (token.contains(",")) {
            String[] xy = token.split(",");
            int x = Integer.parseInt(xy[0]), y = Integer.parseInt(xy[1]);
            send(DOWN, x, y);
            draw(xy.length == 3 ? Integer.parseInt(xy[2]) : 2);
            send(UP, x, y);
            draw(2);
        } else draw(Integer.parseInt(token));
    }
    public static void main(String[] args) throws Exception {
        if (!setup(WIDTH * SCALE, HEIGHT * SCALE)) throw new IllegalStateException("No GLES 1.x EGL pbuffer");
        Smoke test = new Smoke(new File(args[0]), new File(args[1]));
        try {
            test.start(WIDTH, HEIGHT);
            for (int i = 2; i < args.length; ++i) test.run(args[i]);
        } finally {
            test.close();
        }
    }
}
