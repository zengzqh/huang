package org.aurumblade.offline;

import java.io.*;
import java.net.*;
import java.util.concurrent.ArrayBlockingQueue;

/** One host and one companion. A frame is acknowledged by the next input
 * sample, so neither end accumulates a queue of obsolete video or commands. */
final class LanLink implements Closeable {
    private static final int MAGIC = 0x41424c31; // ABL1
    private static final int MAX_JPEG = 256 * 1024;
    static final class Frame {
        final int width;
        final int[] state;
        final byte[] jpeg;
        Frame(int width, int[] state, byte[] jpeg) {
            this.width = width;
            this.state = state;
            this.jpeg = jpeg;
        }
    }
    interface Events {
        void listening(int port);
        void connected(boolean ready);
        void received(Frame frame) throws IOException;
        void error(String reason);
    }

    private final Events events;
    private final ArrayBlockingQueue<Frame> frames = new ArrayBlockingQueue<>(1);
    private volatile ServerSocket server;
    private volatile Socket peer;
    private volatile boolean closed;
    volatile boolean paired;
    volatile int controls;
    private volatile long lastInput;

    LanLink(Events events) { this.events = events; }

    int sample() {
        if (!paired) return -1;
        return System.nanoTime() - lastInput < 500_000_000L ? controls : 0;
    }

    void offer(Frame frame) {
        if (!paired || frame.jpeg.length > MAX_JPEG) return;
        frames.poll();
        frames.offer(frame);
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
                        DataInputStream in = new DataInputStream(socket.getInputStream());
                        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
                        if (in.readInt() != MAGIC || in.readInt() != code) {
                            out.writeInt(0);
                            out.flush();
                            Thread.sleep(500);
                            continue;
                        }
                        out.writeInt(MAGIC);
                        out.flush();
                        controls = 0;
                        paired = true;
                        events.connected(true);
                        while (!closed) {
                            Frame frame = frames.poll(1, java.util.concurrent.TimeUnit.SECONDS);
                            if (frame == null) out.writeInt(0); // paused host: heartbeat
                            else {
                                out.writeInt(frame.jpeg.length);
                                out.writeInt(frame.width);
                                for (int n : frame.state) out.writeInt(n);
                                out.write(frame.jpeg);
                            }
                            out.flush();
                            controls = in.readUnsignedByte() & 31;
                            lastInput = System.nanoTime();
                        }
                    } catch (IOException lost) {
                        if (listener.isClosed()) break;
                    } finally {
                        if (paired) {
                            paired = false;
                            frames.clear();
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
                DataOutputStream out = new DataOutputStream(socket.getOutputStream());
                DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
                out.writeInt(MAGIC);
                out.writeInt(code);
                if (in.readInt() != MAGIC) {
                    events.error("房间码错误或版本不匹配");
                    return;
                }
                paired = true;
                events.connected(true);
                while (!closed) {
                    int length = in.readInt();
                    if (length < 0 || length > MAX_JPEG) throw new IOException();
                    if (length != 0) {
                        int width = in.readInt();
                        if (width != 480 && width != 568) throw new IOException();
                        int[] state = new int[7];
                        for (int i = 0; i < state.length; i++) state[i] = in.readInt();
                        byte[] jpeg = new byte[length];
                        in.readFully(jpeg);
                        events.received(new Frame(width, state, jpeg));
                    }
                    out.writeByte(controls & 31);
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
