package org.aurumblade.offline;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

import java.io.IOException;
import java.io.InputStream;

/** Non-interactive projection of the other hero into this phone's own camera.
 * Use the bundled base outfits, never texture identifiers supplied by a peer. */
final class TeammateView extends View {
    private final int width;
    private final String player;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Bitmap[] heads = new Bitmap[12], armor = new Bitmap[3];
    private final Bitmap[] feet = new Bitmap[2];
    private Bitmap sword;
    private int[] peer;
    private int x, y;
    private long lastMove;
    private boolean overlapping;

    TeammateView(Context context, int width, String player) {
        super(context);
        this.width = width;
        this.player = player;
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setFakeBoldText(true);
        paint.setTextSize(10);
        try {
            Bitmap hair = sheet("head"), clothes = sheet("armor"), boots = sheet("boots");
            for (int i = 0; i < heads.length; ++i)
                heads[i] = Bitmap.createBitmap(hair, i % 5 * 19, i / 5 * 19, 19, 19);
            for (int i = 0; i < armor.length; ++i)
                armor[i] = Bitmap.createBitmap(clothes, i * 15, 0, 15, 17);
            feet[0] = Bitmap.createBitmap(boots, 0, 0, 15, 14);
            feet[1] = Bitmap.createBitmap(boots, 15, 0, 15, 14);
            sword = Bitmap.createBitmap(sheet("sword"), 0, 0, 28, 26);
        } catch (IOException e) {
            // The label and health meter remain visible if resources are unavailable.
        }
    }

    private Bitmap sheet(String name) throws IOException {
        try (InputStream in = getContext().getAssets().open("res/" + name + "Image/" + name + "Image_0.png")) {
            Bitmap bitmap = BitmapFactory.decodeStream(in);
            if (bitmap == null) throw new IOException();
            return bitmap;
        }
    }

    void display(int[] local, int[] other) {
        if (other != null) {
            overlapping = Math.abs(other[LanLink.X] - local[LanLink.X]) < 16 &&
                    Math.abs(other[LanLink.Y] - local[LanLink.Y]) < 25;
            x = other[LanLink.X] - local[LanLink.CAMERA_X];
            y = other[LanLink.Y] - local[LanLink.CAMERA_Y];
            if (peer != null && (peer[LanLink.X] != other[LanLink.X] || peer[LanLink.Y] != other[LanLink.Y]))
                lastMove = SystemClock.uptimeMillis();
        }
        peer = other;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        if (peer == null) return;
        float scale = Math.min((float)getWidth() / width, getHeight() / 320f);
        c.translate((getWidth() - width * scale) / 2, (getHeight() - 320 * scale) / 2);
        c.scale(scale, scale);
        if (x < 0 || x > width || y < 0 || y > 320) {
            float dx = x - width / 2f, dy = y - 160;
            float edge = Math.min((width / 2f - 24) / Math.abs(dx), 128 / Math.abs(dy));
            c.translate(width / 2f + dx * edge, 160 + dy * edge);
            label(c, player, 0);
            c.rotate((float)Math.toDegrees(Math.atan2(dy, dx)));
            paint.setStrokeWidth(2);
            c.drawLine(12, -4, 17, 0, paint);
            c.drawLine(12, 4, 17, 0, paint);
            return;
        }
        c.translate(x, y);
        paint.setColor(0x77000000);
        c.drawOval(-11, -3, 11, 2, paint);
        long now = SystemClock.uptimeMillis();
        int step = now - lastMove < 160 ? (int)(now / 120 % 2) * 2 - 1 : 0;
        if (sword != null) {
            int id = peer[LanLink.CLASS], dir = peer[LanLink.DIRECTION] & 7;
            boolean attacking = peer[LanLink.ACTION] == 2 || peer[LanLink.ACTION] >= 6;
            c.save();
            paint.setAlpha(overlapping ? 95 : 255);
            if (dir > 4) c.scale(-1, 1);
            c.drawBitmap(feet[0], -7, -10 + step, paint);
            c.drawBitmap(feet[1], -6, -10 - step, paint);
            c.translate(0, -Math.max(0, step));
            c.drawBitmap(armor[id], -7, -23, paint);
            c.drawBitmap(heads[id * 4 + Math.min(3, Math.min(dir, 8 - dir))], -9, -37, paint);
            c.rotate(attacking ? -30 + (now % 300) * .35f : 45, -6, -12);
            c.drawBitmap(sword, -29, -22, paint);
            paint.setAlpha(255);
            c.restore();
        }
        label(c, player + " Lv." + peer[LanLink.LEVEL], -45);
        paint.setColor(0xdc142339);
        c.drawRect(-17, -43, 17, -39, paint);
        paint.setColor(0xff5df0bd);
        float hp = (float)peer[LanLink.HP] / Math.max(1, peer[LanLink.MAX_HP]);
        c.drawRect(-16, -42, -16 + 32 * Math.max(0, Math.min(1, hp)), -40, paint);
    }

    private void label(Canvas c, String text, int y) {
        paint.setColor(Color.BLACK);
        c.drawText(text, 1, y + 1, paint);
        paint.setColor(0xff87faff);
        c.drawText(text, 0, y, paint);
    }
}
