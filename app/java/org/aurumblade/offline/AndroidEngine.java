package org.aurumblade.offline;

import android.app.Activity;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.SoundPool;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import android.util.LruCache;
import android.util.SparseArray;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

final class AndroidEngine extends Engine {
    private final Activity activity;
    private final SparseArray<Font> fonts = new SparseArray<>();
    private final LruCache<String, int[]> labels = new LruCache<String, int[]>(2 * 1024 * 1024) {
        @Override protected int sizeOf(String key, int[] value) { return value.length * 4; }
    };
    private final AudioAttributes audio = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    private final SoundPool effects = new SoundPool.Builder().setAudioAttributes(audio)
            .setMaxStreams(10).build();
    private final int[] samples = new int[32], streams = new int[10];
    private int nextStream;
    private MediaPlayer music;
    private boolean resumeMusic;

    AndroidEngine(Activity activity) {
        super(activity.getFilesDir());
        this.activity = activity;
    }

    @Override InputStream openAsset(String path) throws IOException {
        return activity.getAssets().open(path);
    }

    // Android's ARGB_8888 backing store on arm64 is already little-endian
    // RGBA with premultiplied alpha, as expected by the game's blend modes.
    private static int[] pixels(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int stride = b.getRowBytes() / 4;
        int[] out = new int[2 + stride * h];
        IntBuffer dst = IntBuffer.wrap(out);
        dst.position(2);
        b.copyPixelsToBuffer(dst);
        b.recycle();
        if (stride != w) {
            for (int y = 1; y < h; ++y)
                System.arraycopy(out, 2 + y * stride, out, 2 + y * w, w);
            out = Arrays.copyOf(out, 2 + w * h);
        }
        out[0] = w;
        out[1] = h;
        return out;
    }

    @Override int[] decode(byte[] bytes) throws IOException {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inScaled = false;
        opts.inMutable = true;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap b = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        if (b == null) throw new IOException("游戏图片解码失败");
        if (b.getConfig() != Bitmap.Config.ARGB_8888) {
            Bitmap converted = b.copy(Bitmap.Config.ARGB_8888, false);
            b.recycle();
            b = converted;
        }
        return pixels(b);
    }

    @Override Font font(int px) {
        Font f = fonts.get(px);
        if (f == null) {
            f = new GameFont(px);
            fonts.put(px, f);
        }
        return f;
    }

    private final class GameFont extends Font {
        final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        GameFont(int size) {
            pen.setTextLocale(Locale.SIMPLIFIED_CHINESE);
            pen.setTextSize(size);
        }
        @Override int ascent() { return (int) -pen.ascent(); }
        @Override int descent() { return (int) pen.descent(); }
        @Override float measure(String s, int from, int to) { return pen.measureText(s, from, to); }
        @Override int[] paint(List<String> lines, int color, int w, int h, int dy, int align) {
            String key = pen.getTextSize() + "/" + color + "/" + w + "/" + h + "/" + dy
                    + "/" + align + "/" + String.join("\n", lines);
            int[] result = labels.get(key);
            if (result != null) return result;
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(b);
            pen.setColor(color);
            pen.setTextAlign(align == 1 ? Paint.Align.CENTER : align == 2 ? Paint.Align.RIGHT : Paint.Align.LEFT);
            int y = ascent();
            for (String line : lines) {
                canvas.drawText(line, w * align * 0.5f, y, pen);
                y += dy;
            }
            result = pixels(b);
            labels.put(key, result);
            return result;
        }
    }

    @Override void notifyUser(String text) {
        activity.runOnUiThread(() -> Toast.makeText(activity, text, Toast.LENGTH_LONG).show());
    }

    private void releaseMusic() {
        if (music != null) music.release();
        music = null;
        resumeMusic = false;
    }

    private void stopEffects() {
        for (int stream : streams) if (stream != 0) effects.stop(stream);
        Arrays.fill(streams, 0);
    }

    void pauseSound() {
        try {
            stopEffects();
            resumeMusic = music != null && music.isPlaying();
            if (resumeMusic) music.pause();
        } catch (IllegalStateException e) { releaseMusic(); }
    }

    void resumeSound() {
        if (resumeMusic && music != null) {
            try { music.start(); }
            catch (IllegalStateException e) { releaseMusic(); }
        }
        resumeMusic = false;
    }

    void release() {
        close();
        releaseMusic();
        effects.release();
        labels.evictAll();
    }

    @Override int command(int cmd, int value) {
        try {
            switch (cmd) {
                case LOAD_MUSIC:
                    releaseMusic();
                    try (AssetFileDescriptor fd = activity.getAssets().openFd("res/sound/" + value + ".mp3")) {
                        music = new MediaPlayer();
                        music.setAudioAttributes(audio);
                        music.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
                        music.prepare();
                    }
                    break;
                case RELEASE_MUSIC: releaseMusic(); break;
                case PLAY_MUSIC:
                    if (music != null) {
                        music.setLooping(value != 0);
                        music.start();
                    }
                    break;
                case MUSIC_PLAYING: return music != null && music.isPlaying() ? 1 : 0;
                case STOP_MUSIC:
                    if (music != null) {
                        if (music.isPlaying()) music.pause();
                        music.seekTo(0);
                    }
                    break;
                case LOAD_FX:
                    if (value >= 0 && value < samples.length && samples[value] == 0) {
                        try (AssetFileDescriptor fd = activity.getAssets().openFd("res/sound/" + value + ".mp3")) {
                            samples[value] = effects.load(fd, 1);
                        }
                    }
                    break;
                case PLAY_FX:
                    if (value >= 0 && value < samples.length && samples[value] != 0) {
                        streams[nextStream] = effects.play(samples[value], 1, 1, 1, 0, 1);
                        nextStream = (nextStream + 1) % streams.length;
                    }
                    break;
                case STOP_FX: stopEffects(); break;
                case VIBRATE:
                    Vibrator v = activity.getSystemService(Vibrator.class);
                    if (value > 0 && v != null && v.hasVibrator()) {
                        v.vibrate(VibrationEffect.createOneShot(Math.min(value, 1000), VibrationEffect.DEFAULT_AMPLITUDE));
                    }
                    break;
                case FINISH: activity.runOnUiThread(activity::finish); break;
                case OFFLINE: notifyUser("离线版不支持联网服务和购买。"); break;
            }
        } catch (IOException | IllegalStateException | SecurityException e) {
            // Audio is optional: a device without a usable decoder can still play.
            Log.w("AurumBlade", "Media command " + cmd, e);
            if (cmd <= STOP_MUSIC) releaseMusic();
        }
        return 0;
    }
}
