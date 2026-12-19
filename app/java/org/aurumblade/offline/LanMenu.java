package org.aurumblade.offline;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.PixelCopy;
import android.widget.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;

/** Only the provider runs the game. DNS-SD advertises the active slot, never
 * its data or pairing code. A guest can send movement and attack buttons only. */
@SuppressWarnings("deprecation")
final class LanMenu {
    private static final String TYPE = "_aurumcoop._tcp.";
    private final GameActivity activity;
    private final GameActivity.GameView view;
    private final FrameLayout root;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final NsdManager nsd;
    private final TextView banner;
    private NsdManager.DiscoveryListener discovery;
    private NsdManager.RegistrationListener registration;
    private volatile Session session;
    private boolean destroyed;

    LanMenu(GameActivity activity, GameActivity.GameView view, FrameLayout root) {
        this.activity = activity;
        this.view = view;
        this.root = root;
        nsd = (NsdManager)activity.getSystemService(Context.NSD_SERVICE);
        banner = new TextView(activity);
        banner.setTextSize(12);
        banner.setTextColor(0xffffffff);
        banner.setBackgroundColor(0xd0123449);
        banner.setPadding(22, 7, 22, 7);
        banner.setOnClickListener(v -> confirmLeave());
    }

    boolean active() { return session != null; }
    boolean guest() { return active() && session.guest; }

    void menu() {
        if (destroyed || activity.isFinishing() || active()) return;
        new AlertDialog.Builder(activity).setTitle("选择游戏模式")
                .setItems(new String[]{"单机模式", "局域网联机 · 双人合作"}, (d, i) -> {
                    if (i == 1) roles();
                }).show();
    }

    private void roles() {
        new AlertDialog.Builder(activity).setTitle("局域网联机 · 请连接同一可信 Wi-Fi")
                .setItems(new String[]{"提供方 · 新建或继续自己的存档", "接受方 · 选择附近联机存档"}, (d, i) -> {
                    if (i == 0) new AlertDialog.Builder(activity).setTitle("提供方 · 三个存档位")
                            .setMessage("在接下来的游戏菜单中选择「新游戏」或「继续游戏」，再选择存档位 1、2、3。进入地图后自动开放该存档。\n\n对方凭房间码加入，可看到游戏画面并操控同伴。进度仅由你 SAVE 保存。")
                            .setNegativeButton("返回", (a, b) -> roles())
                            .setPositiveButton("选择存档", (a, b) -> start(false)).show();
                    else browse();
                }).setNegativeButton("返回", (d, i) -> menu()).show();
    }

    private void toast(String message) { Toast.makeText(activity, message, Toast.LENGTH_LONG).show(); }

    private void browse() {
        Map<String, NsdServiceInfo> rooms = new LinkedHashMap<>();
        ArrayAdapter<String> adapter = new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("正在寻找附近联机存档…")
                .setAdapter(adapter, (d, i) -> {
                    NsdServiceInfo info = rooms.get(adapter.getItem(i));
                    stopSearch();
                    if (info == null) { browse(); return; }
                    EditText code = new EditText(activity);
                    code.setHint("输入提供方屏幕上的六位房间码");
                    code.setInputType(InputType.TYPE_CLASS_NUMBER);
                    new AlertDialog.Builder(activity).setTitle(info.getServiceName()).setView(code)
                            .setMessage("你控制蓝色战灵，与提供方共享视野。左侧移动，右侧长按攻击，进度保存在提供方。")
                            .setNegativeButton("返回", (a, b) -> browse())
                            .setPositiveButton("加入", (a, b) -> {
                                String digits = code.getText().toString();
                                if (!digits.matches("[0-9]{6}")) { toast("请输入六位房间码"); browse(); return; }
                                start(true).resolve(info, Integer.parseInt(digits));
                            }).show();
                }).setNegativeButton("返回", (d, i) -> roles()).create();
        discovery = new NsdManager.DiscoveryListener() {
            private void update(NsdServiceInfo info, boolean add) {
                ui.post(() -> {
                    if (discovery != this || !dialog.isShowing()) return;
                    String name = info.getServiceName();
                    if (add) rooms.put(name, info); else rooms.remove(name);
                    adapter.clear();
                    adapter.addAll(rooms.keySet());
                    dialog.setTitle(rooms.isEmpty() ? "搜索中 · 请等待提供方进入地图" : "选择附近联机存档");
                });
            }
            public void onServiceFound(NsdServiceInfo info) { update(info, true); }
            public void onServiceLost(NsdServiceInfo info) { update(info, false); }
            public void onStartDiscoveryFailed(String type, int error) {
                ui.post(() -> { if (discovery == this) dialog.setTitle("搜索失败，请检查 Wi-Fi 并重试"); });
            }
            public void onDiscoveryStarted(String type) { }
            public void onDiscoveryStopped(String type) { }
            public void onStopDiscoveryFailed(String type, int error) { }
        };
        dialog.setOnDismissListener(d -> stopSearch());
        dialog.show();
        try { nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, discovery); }
        catch (RuntimeException e) { dialog.setTitle("无法使用局域网发现，请检查网络"); }
    }

    private void stopSearch() {
        if (discovery == null) return;
        try { nsd.stopServiceDiscovery(discovery); } catch (RuntimeException ignored) { }
        discovery = null;
    }

    private void unpublish() {
        if (registration == null) return;
        try { nsd.unregisterService(registration); } catch (RuntimeException ignored) { }
        registration = null;
    }

    private Session start(boolean guest) {
        Session next = new Session(guest);
        session = next;
        root.addView(next.overlay, new FrameLayout.LayoutParams(-1, -1));
        root.addView(banner, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        banner.setText(guest ? "正在连接… · 点此退出" : "提供方 · 请选择新游戏或继续游戏 · 退出");
        if (guest) view.play(false);
        return next;
    }

    void confirmLeave() {
        new AlertDialog.Builder(activity).setTitle("退出局域网联机？")
                .setMessage("提供方将继续单机游戏，不会自动保存。")
                .setNegativeButton("取消", null).setPositiveButton("退出联机", (d, i) -> leave()).show();
    }

    private void leave() {
        Session old = session;
        if (old == null) return;
        session = null;
        unpublish();
        old.link.close();
        if (old.encoder != null) old.encoder.quitSafely();
        root.removeView(old.overlay);
        root.removeView(banner);
        if (!destroyed && old.guest) {
            activity.resumeLocal();
            menu();
        }
    }

    void pause() { if (guest()) session.link.controls = 0; }
    void destroy() { destroyed = true; stopSearch(); leave(); }

    // Called on the GL thread. Never block a game tick on network or JPEG work.
    void afterDraw(Engine game) {
        Session current = session;
        int[] state = new int[7];
        game.coop(current == null || current.guest ? -1 : current.link.sample(), state);
        if (state[0] != 0) ui.post(() -> {
            if (session != null && !session.guest) leave();
            menu();
        });
        if (current != null && !current.guest) ui.post(() -> {
            if (session == current) current.frame(state);
        });
    }

    private final class Session implements LanLink.Events {
        final boolean guest;
        final LanLink link = new LanLink(this);
        final CompanionView overlay;
        final int code = 100000 + new SecureRandom().nextInt(900000);
        final int room = 1000 + new SecureRandom().nextInt(9000);
        int slot, port;
        HandlerThread encoder;
        Handler worker;
        Bitmap capture;
        volatile boolean copying;
        volatile boolean pendingDisplay;

        Session(boolean guest) {
            this.guest = guest;
            overlay = new CompanionView(activity, view.canvasWidth, guest ? link : null);
        }

        void resolve(NsdServiceInfo info, int pin) {
            try {
                nsd.resolveService(info, new NsdManager.ResolveListener() {
                    public void onResolveFailed(NsdServiceInfo info, int code) { error("房间已失效，请重新搜索"); }
                    public void onServiceResolved(NsdServiceInfo result) {
                        if (session != Session.this) return;
                        InetAddress address = result.getHost();
                        if (!LanLink.localAddress(address) || address.isLoopbackAddress()) {
                            error("不是有效的局域网地址");
                            return;
                        }
                        link.join(address, result.getPort(), pin);
                    }
                });
            } catch (RuntimeException e) { error("无法解析附近房间"); }
        }

        void frame(int[] state) {
            if (state[1] != 0 && slot != state[1]) {
                if (slot != 0) { leave(); toast("切换存档，房间已关闭"); return; }
                slot = state[1];
                link.host(code);
            }
            if (!link.paired) return;
            overlay.display(null, view.canvasWidth, state);
            if (copying || !view.getHolder().getSurface().isValid()) return;
            if (encoder == null) {
                encoder = new HandlerThread("LAN capture");
                encoder.start();
                worker = new Handler(encoder.getLooper());
                capture = Bitmap.createBitmap(view.canvasWidth, 320, Bitmap.Config.ARGB_8888);
            }
            copying = true;
            try {
                // SurfaceView only: no dialogs, WebDAV credentials or system UI.
                PixelCopy.request(view, capture, result -> {
                    try {
                        if (result != PixelCopy.SUCCESS || session != this) return;
                        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                        if (capture.compress(Bitmap.CompressFormat.JPEG, 80, bytes))
                            link.offer(new LanLink.Frame(view.canvasWidth, state, bytes.toByteArray()));
                    } finally { copying = false; }
                }, worker);
            } catch (IllegalArgumentException unavailable) { copying = false; }
        }

        @Override public void listening(int port) {
            ui.post(() -> {
                if (session != this) return;
                this.port = port;
                publish();
            });
        }

        void publish() {
            String title = "黄金之剑 " + room + " · 存档 " + slot;
            banner.setText("房间 " + room + " · 码 " + code + " · 退出");
            NsdServiceInfo info = new NsdServiceInfo();
            info.setServiceType(TYPE);
            info.setServiceName(title);
            info.setPort(port);
            registration = new NsdManager.RegistrationListener() {
                public void onServiceRegistered(NsdServiceInfo service) { }
                public void onServiceUnregistered(NsdServiceInfo service) { }
                public void onUnregistrationFailed(NsdServiceInfo service, int code) { }
                public void onRegistrationFailed(NsdServiceInfo service, int code) { error("发布房间失败，请检查 Wi-Fi"); }
            };
            try { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, registration); }
            catch (RuntimeException e) { error("无法发布局域网房间"); }
        }

        @Override public void connected(boolean ready) {
            ui.post(() -> {
                if (session != this) return;
                if (ready) {
                    if (!guest) unpublish();
                    banner.setText(guest ? "接受方 · 2P 战灵 · 退出" : "提供方 · 存档 " + slot + " · 双人合作中 · 退出");
                } else {
                    overlay.display(null, view.canvasWidth, null);
                    publish();
                }
            });
        }

        @Override public void received(LanLink.Frame frame) throws IOException {
            if (pendingDisplay) return;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(frame.jpeg, 0, frame.jpeg.length, bounds);
            if (bounds.outWidth != frame.width || bounds.outHeight != 320 || !"image/jpeg".equals(bounds.outMimeType))
                throw new IOException("Invalid frame");
            Bitmap image = BitmapFactory.decodeByteArray(frame.jpeg, 0, frame.jpeg.length);
            if (image == null) throw new IOException("Invalid JPEG");
            pendingDisplay = true;
            ui.post(() -> {
                if (session == this) overlay.display(image, frame.width, frame.state);
                pendingDisplay = false;
            });
        }

        @Override public void error(String reason) {
            ui.post(() -> { if (session == this) { toast(reason); leave(); } });
        }
    }
}
