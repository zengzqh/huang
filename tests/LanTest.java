package org.aurumblade.offline;

import java.net.InetAddress;
import java.util.concurrent.*;

/** Real TCP loopback test without Android discovery/graphics. */
public final class LanTest implements LanLink.Events {
    private final BlockingQueue<Integer> events = new LinkedBlockingQueue<>();
    public void listening(int port) { events.add(port); }
    public void connected(boolean ready) { events.add(ready ? 1 : 0); }
    public void error(String reason) { events.add(-1); }
    public void received(LanLink.Frame frame) { events.add(frame.state[2] + frame.jpeg[0]); }
    private int next() throws Exception {
        Integer n = events.poll(5, TimeUnit.SECONDS);
        if (n == null) throw new AssertionError("timeout");
        return n;
    }
    private void expect(int n) throws Exception {
        int value = next();
        if (value != n) throw new AssertionError("Expected " + n + ", got " + value);
    }
    public static void main(String[] args) throws Exception {
        LanTest host = new LanTest(), client = new LanTest();
        InetAddress local = InetAddress.getLoopbackAddress();
        try (LanLink server = new LanLink(host)) {
            server.host(123456);
            int port = host.next();
            try (LanLink wrong = new LanLink(client)) {
                wrong.join(local, port, 999999);
                client.expect(-1);
            }
            try (LanLink guest = new LanLink(client)) {
                guest.controls = 18;
                guest.join(local, port, 123456);
                host.expect(1);
                client.expect(1);
                for (int i = 0; i < 2; i++) {
                    server.offer(new LanLink.Frame(568, new int[]{0, 3, 44, 88, 0, 0, 0}, new byte[]{7}));
                    client.expect(51);
                }
                if (server.sample() != 18) throw new AssertionError("Guest actions missing");
            }
            host.expect(0);
            if (server.sample() != -1) throw new AssertionError("Disconnected guest still active");
        }
    }
}
