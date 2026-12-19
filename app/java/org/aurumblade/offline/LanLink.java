package org.aurumblade.offline;

import java.io.*;
import java.net.*;
import java.util.concurrent.TimeUnit;

/** Both phones run the full game. Only the newest field snapshot is exchanged;
 * cumulative per-monster damage tolerates skipped and repeated packets. */
final class LanLink implements Closeable {
    private static final int MAGIC = 0x41424c32; // ABL2, incompatible with the old screen stream
    static final int WORDS = 13 + 40 * 8; // native/machine.h: PARTY_WORDS
    static final int SLOT = 1, MAP = 2, X = 3, Y = 4, HP = 5, MAX_HP = 6,
            LEVEL = 7, CLASS = 8, DIRECTION = 9, ACTION = 10, CAMERA_X = 11, CAMERA_Y = 12;
    private static final int[] IDLE = new int[WORDS];

    interface Events {
        void listening(int port);
        void connected(boolean ready);
        void error(String reason);
    }

    private final Events events;
    private volatile int[] local = IDLE, remote;
    private volatile long lastTick;
    private volatile ServerSocket server;
    private volatile Socket peer;
    private volatile boolean closed;
    volatile boolean paired;
    LanLink(Events events) { this.events = events; }

    // Published arrays are immutable. Neither the renderer nor the networking
    // thread waits for the other device to finish a menu, load or cutscene.
    void offer(int[] state) {
        if (state.length != WORDS) throw new IllegalArgumentException();
        local = state;
        lastTick = System.nanoTime();
    }

    void idle() { local = IDLE; }
    int[] sample() { return paired ? remote : null; }

    private void write(DataOutputStream out) throws IOException {
        int[] state = System.nanoTime() - lastTick < 750_000_000L ? local : IDLE;
        for (int word : state) out.writeInt(word);
        out.flush();
    }

    private void read(DataInputStream in) throws IOException {
        int[] state = new int[WORDS];
        for (int i = 0; i < WORDS; i++) state[i] = in.readInt();
        if (state[SLOT] < 0 || state[SLOT] > 3 || state[MAP] < 0 || state[MAP] >= 278 ||
                state[X] < -1024 || state[X] > 2048 || state[Y] < -1024 || state[Y] > 2048 ||
                state[CLASS] < 0 || state[CLASS] > 2 || state[LEVEL] < 0 || state[LEVEL] > 200)
            throw new IOException("Invalid player snapshot");
        remote = state;
    }

    static boolean localAddress(InetAddress address) {
        if (address == null) return false;
        return address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isLinkLocalAddress() ||
                (address instanceof Inet6Address && (address.getAddress()[0] & 0xfe) == 0xfc);
    }

    void host(int code) {
        new Thread(() -> {
            try (ServerSocket listener = new ServerSocket(0, 2)) {
                server = listener;
                if (closed) return;
                events.listening(listener.getLocalPort());
                while (!closed) {
                    try (Socket socket = listener.accept()) {
                        peer = socket;
                        if (closed) return;
                        if (!localAddress(socket.getInetAddress())) continue;
                        socket.setTcpNoDelay(true);
                        socket.setSoTimeout(4000);
                        DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
                        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
                        if (in.readInt() != MAGIC || in.readInt() != code) {
                            out.writeInt(0);
                            out.flush();
                            Thread.sleep(500);
                            continue;
                        }
                        out.writeInt(MAGIC);
                        out.flush();
                        paired = true;
                        events.connected(true);
                        while (!closed) {
                            long next = System.nanoTime() + 50_000_000L;
                            write(out);
                            read(in);
                            long delay = next - System.nanoTime();
                            if (delay > 0) TimeUnit.NANOSECONDS.sleep(delay);
                        }
                    } catch (IOException lost) {
                        if (listener.isClosed()) break;
                    } finally {
                        if (paired) {
                            paired = false;
                            remote = null;
                            idle();
                            if (!closed) events.connected(false);
                        }
                    }
                }
            } catch (IOException | InterruptedException | SecurityException e) {
                if (!closed) events.error("无法创建局域网房间");
            }
        }, "LAN host").start();
    }

    void join(InetAddress address, int port, int code) {
        new Thread(() -> {
            try (Socket socket = new Socket()) {
                peer = socket;
                if (closed) return;
                if (!localAddress(address)) throw new IOException();
                socket.connect(new InetSocketAddress(address, port), 5000);
                socket.setTcpNoDelay(true);
                socket.setSoTimeout(6000);
                DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
                DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
                out.writeInt(MAGIC);
                out.writeInt(code);
                out.flush();
                if (in.readInt() != MAGIC) {
                    events.error("房间码错误或版本不匹配");
                    return;
                }
                paired = true;
                events.connected(true);
                while (!closed) {
                    read(in);
                    write(out);
                }
            } catch (IOException | SecurityException | IllegalArgumentException e) {
                if (!closed) events.error(paired ? "与提供方的连接已断开" : "连接失败，请检查房间是否已满或已关闭");
            } finally { paired = false; }
        }, "LAN guest").start();
    }

    @Override public void close() {
        closed = true;
        paired = false;
        try { if (server != null) server.close(); } catch (IOException ignored) { }
        try { if (peer != null) peer.close(); } catch (IOException ignored) { }
    }
}
