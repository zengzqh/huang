package org.aurumblade.offline;

import android.app.AlertDialog;
import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.widget.*;

import java.net.InetAddress;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;

/** DNS-SD advertises the room, never save contents or the pairing code. */
@SuppressWarnings("deprecation")
final class LanMenu {
    private static final String TYPE = "_aurumduo._tcp.";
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
    void toggle() { if (active()) confirmLeave(); else roles(); }

    void menu() {
        if (destroyed || activity.isFinishing() || active()) return;
        new AlertDialog.Builder(activity).setTitle("选择游戏模式")
                .setItems(new String[]{"单机模式", "局域网联机 · 双人合作"}, (d, i) -> {
                    if (i == 1) roles();
                }).show();
    }

    private void roles() {
        new AlertDialog.Builder(activity).setTitle("局域网联机 · 请连接同一可信 Wi-Fi")
                .setItems(new String[]{"提供方 · 新建或继续自己的存档", "接受方 · 加入房间，使用自己的角色"}, (d, i) -> {
                    if (i == 0) new AlertDialog.Builder(activity).setTitle("提供方 · 三个存档位")
                            .setMessage("新建或继续本机角色，进入地图后显示房间码。已在游戏中则直接开放房间。\n\n两人各自操作、各自 SAVE，在相同地图会合打怪。")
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
                            .setMessage("加入后新建或继续本机角色；若已在游戏中则使用当前角色。双方独立视角、背包和存档，进入相同地图后会合。")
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
        return next;
    }

    void confirmLeave() {
        new AlertDialog.Builder(activity).setTitle("退出局域网联机？")
                .setMessage("退出后双方都能继续单机游玩。进度请各自在本机 SAVE 保存。")
                .setNegativeButton("取消", null).setPositiveButton("退出联机", (d, i) -> leave()).show();
    }

    private void leave() {
        Session old = session;
        if (old == null) return;
        session = null;
        unpublish();
        old.link.close();
        root.removeView(old.overlay);
        root.removeView(banner);
    }

    void pause() { if (session != null) session.link.idle(); }
    void destroy() { destroyed = true; stopSearch(); leave(); }

    // Both phones always run their own engine with normal touch and audio.
    private final int[] solo = new int[LanLink.WORDS];
    void afterDraw(Engine game) {
        Session current = session;
        boolean online = current != null && current.link.paired;
        int[] peer = online ? current.link.sample() : null;
        int[] state = current == null ? solo : new int[LanLink.WORDS];
        game.coop(online ? (current.guest ? 2 : 1) : 0, peer, state);
        if (state[0] != 0) {
            ui.post(() -> {
                if (session != null) leave();
                menu();
            });
        } else if (current != null) {
            if (online) current.link.offer(state);
            ui.post(() -> { if (session == current) current.frame(state, peer); });
        }
    }

    private final class Session implements LanLink.Events {
        final boolean guest;
        final LanLink link = new LanLink(this);
        final TeammateView overlay;
        final int code = 100000 + new SecureRandom().nextInt(900000);
        final int room = 1000 + new SecureRandom().nextInt(9000);
        int slot, port;
        String status = "";

        Session(boolean guest) {
            this.guest = guest;
            overlay = new TeammateView(activity, view.canvasWidth, guest ? "1P" : "2P");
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

        void frame(int[] state, int[] peer) {
            if (state[LanLink.SLOT] != 0 && slot != state[LanLink.SLOT]) {
                if (slot != 0) { leave(); toast("切换存档，房间已关闭"); return; }
                slot = state[LanLink.SLOT];
                if (!guest) link.host(code);
            }
            if (!link.paired) return;
            boolean here = state[LanLink.SLOT] > 0;
            boolean there = peer != null && peer[LanLink.SLOT] > 0;
            boolean together = here && there && state[LanLink.MAP] == peer[LanLink.MAP];
            overlay.display(state, together ? peer : null);
            String next;
            if (slot == 0) next = "已连接 · 请新建或继续本机角色";
            else if (!there) next = "等待队友进入地图";
            else if (!here) next = "联机中 · 本机存档 " + slot;
            else if (!together) next = "本机地图 " + state[LanLink.MAP] + " · 队友地图 " + peer[LanLink.MAP];
            else next = "同图合作 · 队友 Lv." + peer[LanLink.LEVEL] + "  HP " + peer[LanLink.HP];
            if (!next.equals(status)) {
                status = next;
                banner.setText(next + " · 退出");
            }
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
                    status = "";
                } else {
                    overlay.display(null, null);
                    publish();
                }
            });
        }

        @Override public void error(String reason) {
            ui.post(() -> { if (session == this) { toast(reason); leave(); } });
        }
    }
}
