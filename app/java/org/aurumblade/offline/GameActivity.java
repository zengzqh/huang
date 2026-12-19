package org.aurumblade.offline;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Point;
import android.media.AudioManager;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.window.OnBackInvokedDispatcher;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

public final class GameActivity extends Activity {
    private GameView view;
    LanMenu lan;
    private boolean resumed;
    private AlertDialog confirmation;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.BLACK);
        view = new GameView();
        if (Engine.PLAYTEST) lan = new LanMenu(this, view, frame);
        frame.addView(view, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        if (Engine.PLAYTEST) frame.addView(new ModMenu(this, view).button(), new FrameLayout.LayoutParams(-2, -2,
                Gravity.TOP | Gravity.START));
        setContentView(frame);
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::confirmExit);
        }
    }

    private void confirmExit() {
        if (lan != null && lan.active()) { lan.confirmLeave(); return; }
        if (confirmation != null && confirmation.isShowing()) return;
        confirmation = new AlertDialog.Builder(this).setTitle("退出黄金之剑？")
                .setMessage("尚未保存的进度会丢失。")
                .setNegativeButton("继续游戏", null)
                .setPositiveButton("退出", (dialog, which) -> finish()).show();
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() { confirmExit(); }

    @SuppressWarnings("deprecation")
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController bars = getWindow().getInsetsController();
            if (bars != null) {
                bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                bars.hide(WindowInsets.Type.systemBars());
            }
        } else if (focused) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
        view.play(resumed && focused);
    }

    void resumeLocal() { view.play(resumed && hasWindowFocus()); }

    @Override protected void onDestroy() {
        if (lan != null) lan.destroy();
        super.onDestroy();
    }

    @Override protected void onPause() {
        resumed = false;
        if (lan != null) lan.pause();
        view.play(false);
        view.onPause();
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        view.onResume();
        view.play(hasWindowFocus());
    }

    final class GameView extends GLSurfaceView implements GLSurfaceView.Renderer {
        private static final int HEIGHT = 320;
        final int canvasWidth;
        final AndroidEngine game = new AndroidEngine(GameActivity.this);
        private final SparseArray<Point> fingers = new SparseArray<>(2);
        private boolean playing;
        private volatile boolean failed;

        GameView() {
            super(GameActivity.this);
            // Choose the original 3:2 or widescreen game layout once. Keep the
            // canvas stable across inset/size changes; never stretch the sprites.
            DisplayMetrics screen = getResources().getDisplayMetrics();
            canvasWidth = screen.widthPixels * 3 >= screen.heightPixels * 5 ? 568 : 480;
            setKeepScreenOn(true);
            setEGLContextClientVersion(1);
            setEGLConfigChooser(false);
            setPreserveEGLContextOnPause(true);
            getHolder().setFixedSize(canvasWidth * Engine.SCALE, HEIGHT * Engine.SCALE);
            setRenderer(this);
            setRenderMode(RENDERMODE_WHEN_DIRTY);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int w = MeasureSpec.getSize(widthSpec), h = MeasureSpec.getSize(heightSpec);
            setMeasuredDimension(Math.min(w, h * canvasWidth / HEIGHT), Math.min(h, w * HEIGHT / canvasWidth));
        }

        // Original update and paint are coupled at 20 Hz. Never advance at the
        // phone's 60/90/120 Hz refresh rate or let a slow frame queue up work.
        private final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!playing || failed) return;
                requestRender();
                postDelayed(this, 50);
            }
        };

        void play(boolean active) {
            if (active && lan != null && lan.guest()) return;
            if (playing == active || failed) return;
            playing = active;
            if (active) {
                queueEvent(game::resumeSound);
                post(tick);
            } else {
                removeCallbacks(tick);
                releaseFingers();
                queueEvent(game::pauseSound);
            }
        }

        @Override public void onSurfaceCreated(GL10 gl, EGLConfig config) {
            try {
                if (Engine.PLAYTEST) SaveParts.recover(getFilesDir());
                game.start(canvasWidth, HEIGHT);
            } catch (Exception e) { report(e); }
        }

        @Override public void onSurfaceChanged(GL10 gl, int w, int h) { gl.glViewport(0, 0, w, h); }

        @Override public void onDrawFrame(GL10 gl) {
            if (failed) return;
            try {
                game.send(Engine.DRAW, 0, 0);
                if (lan != null) lan.afterDraw(game);
            }
            catch (Exception e) { report(e); }
        }

        void restore(SaveParts parts, int mask) {
            play(false);
            queueEvent(() -> {
                try {
                    parts.restore(getFilesDir(), mask);
                    failed = true; // prevent old state from writing over restored files
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing()) return;
                        android.widget.Toast.makeText(GameActivity.this, "还原完成", android.widget.Toast.LENGTH_SHORT).show();
                        recreate();
                    });
                } catch (Exception e) { report(e); }
            });
        }

        private void input(int action, int x, int y) {
            queueEvent(() -> {
                if (failed) return;
                try { game.send(action, x, y); }
                catch (Exception e) { report(e); }
            });
        }

        // Pointer indices can change mid-gesture. Release *both* the movement
        // pad and the action button on a system gesture or loss of focus.
        private void releaseFingers() {
            for (int i = 0; i < fingers.size(); ++i) {
                Point p = fingers.valueAt(i);
                input(Engine.UP, p.x, p.y);
            }
            fingers.clear();
        }

        private void touch(MotionEvent event, int i, int action) {
            int id = event.getPointerId(i);
            Point p = fingers.get(id);
            if (action == Engine.DOWN && fingers.size() < 2) {
                p = new Point();
                fingers.put(id, p);
            }
            if (p == null) return;
            // Coordinates are local to the scaled view, not the whole display.
            int x = (int)(event.getX(i) * canvasWidth / getWidth());
            int y = (int)(event.getY(i) * HEIGHT / getHeight());
            p.set(Math.max(0, Math.min(canvasWidth - 1, x)), Math.max(0, Math.min(HEIGHT - 1, y)));
            input(action, p.x, p.y);
            if (action == Engine.UP) fingers.remove(id);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (!playing || failed) return true;

            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_CANCEL: releaseFingers(); break;
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_POINTER_DOWN: touch(event, event.getActionIndex(), Engine.DOWN); break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_POINTER_UP: touch(event, event.getActionIndex(), Engine.UP); break;
                case MotionEvent.ACTION_MOVE:
                    for (int i = 0; i < event.getPointerCount(); ++i) touch(event, i, Engine.MOVE);
                    break;
            }
            return true;
        }

        private void report(Exception e) {
            failed = true;
            Log.e("AurumBlade", "Game error", e);
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    new AlertDialog.Builder(GameActivity.this).setTitle("游戏运行出错")
                            .setMessage(String.valueOf(e.getMessage())).setCancelable(false)
                            .setPositiveButton("关闭", (d, i) -> finish()).show();
                }
            });
        }

        @Override protected void onDetachedFromWindow() {
            removeCallbacks(tick);
            super.onDetachedFromWindow(); // stops the GL thread before freeing its native state
            game.release();
        }
    }
}
