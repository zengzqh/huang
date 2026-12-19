package org.aurumblade.offline;

import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;

/** Both devices paint the same world-space spirit above the host's game surface. */
final class CompanionView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final LanLink guest;
    private int width;
    private int[] state;
    private Bitmap scene;
    private float scale, left, top;
    private float padX, padY;

    CompanionView(Context context, int width, LanLink guest) {
        super(context);
        this.width = width;
        this.guest = guest;
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setFakeBoldText(true);
        if (guest != null) setBackgroundColor(Color.BLACK);
    }

    void display(Bitmap bitmap, int width, int[] state) {
        scene = bitmap;
        this.width = width;
        this.state = state;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        scale = Math.min((float)getWidth() / width, getHeight() / 320f);
        left = (getWidth() - width * scale) / 2;
        top = (getHeight() - 320 * scale) / 2;
        c.translate(left, top);
        c.scale(scale, scale);
        if (scene != null) c.drawBitmap(scene, 0, 0, paint);
        if (state != null && state[1] > 0) spirit(c, state[2], state[3]);
        if (guest == null) return;
        if (scene == null) label(c, "等待提供方画面…", width / 2f, 160);
        disc(c, 62, 254, 45, 0xbb142135);
        disc(c, 62 + padX, 254 + padY, 17, 0xee77ebff);
        disc(c, width - 50, 267, 34, (guest.controls & 16) == 0 ? 0xcc155779 : 0xff26aac4);
        label(c, "攻击", width - 50, 272);
    }

    private void spirit(Canvas c, int x, int y) {
        float bob = (float)Math.sin(android.os.SystemClock.uptimeMillis() / 165.0) * 2;
        float cy = y - 19 + bob;
        if (state[4] > 7) {
            paint.setStrokeWidth(4);
            paint.setColor(0xbb18eafa);
            c.drawLine(x, cy, state[5], state[6] - 12, paint);
            paint.setStrokeWidth(1.5f);
            paint.setColor(Color.WHITE);
            c.drawLine(x, cy, state[5], state[6] - 12, paint);
        }
        paint.setColor(0x75000000);
        c.drawOval(x - 10, y - 3, x + 10, y + 2, paint);
        for (int side = -1; side <= 1; side += 2) {
            c.save();
            c.rotate(side * (30 + bob * 6), x, cy);
            paint.setColor(0xee82f6ff);
            c.drawOval(x + side * 11 - 4, cy - 13, x + side * 11 + 4, cy + 1, paint);
            c.restore();
        }
        disc(c, x, cy, 10, 0xff134775);
        disc(c, x, cy, 8, 0xff31dce6);
        disc(c, x, cy + 1, 6, 0xff123155);
        disc(c, x - 3, cy, 1.6f, Color.WHITE);
        disc(c, x + 3, cy, 1.6f, Color.WHITE);
        label(c, "2P", x, cy - 15);
    }

    private void disc(Canvas c, float x, float y, float r, int color) {
        paint.setColor(color);
        c.drawCircle(x, y, r, paint);
    }
    private void label(Canvas c, String text, float x, float y) {
        paint.setTextSize(12);
        paint.setColor(Color.BLACK);
        c.drawText(text, x + 1, y + 1, paint);
        paint.setColor(Color.WHITE);
        c.drawText(text, x, y, paint);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (guest == null || scale == 0) return false;
        int action = e.getActionMasked(), keys = 0;
        padX = padY = 0;
        if (action != MotionEvent.ACTION_CANCEL && action != MotionEvent.ACTION_UP) {
            for (int i = 0; i < e.getPointerCount(); i++) {
                if (action == MotionEvent.ACTION_POINTER_UP && i == e.getActionIndex()) continue;
                float x = (e.getX(i) - left) / scale, y = (e.getY(i) - top) / scale;
                if (x > width - 120 && y > 190) keys |= 16;
                if (x < 155 && y > 145) {
                    padX = Math.max(-27, Math.min(27, x - 62));
                    padY = Math.max(-27, Math.min(27, y - 254));
                    if (Math.abs(padX) > 9) keys |= padX < 0 ? 1 : 2;
                    if (Math.abs(padY) > 9) keys |= padY < 0 ? 4 : 8;
                }
            }
        }
        guest.controls = keys;
        invalidate();
        return true;
    }
}
