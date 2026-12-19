package org.aurumblade.offline;

import java.net.InetAddress;
import java.util.concurrent.*;

/** Real TCP loopback test without Android discovery/graphics. */
public final class LanTest implements LanLink.Events {
    private final BlockingQueue<Integer> events = new LinkedBlockingQueue<>();
    public void listening(int port) { events.add(port); }
    public void connected(boolean ready) { events.add(ready ? 1 : 0); }
    public void error(String reason) { events.add(-1); }
    private static void checkPlayer(LanLink link, int slot, int hp) throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (System.nanoTime() < until) {
            int[] other = link.sample();
            if (other != null && other[LanLink.SLOT] == slot && other[LanLink.HP] == hp) return;
            Thread.sleep(10);
        }
        throw new AssertionError("missing remote hero");
    }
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
                guest.join(local, port, 123456);
                host.expect(1);
                client.expect(1);
                int[] one = new int[LanLink.WORDS], two = new int[LanLink.WORDS];
                one[LanLink.SLOT] = 1;
                two[LanLink.SLOT] = 3;
                one[LanLink.HP] = 290;
                two[LanLink.HP] = 711;
                server.offer(one);
                guest.offer(two);
                checkPlayer(server, 3, 711);
                checkPlayer(guest, 1, 290);
                guest.idle();
                checkPlayer(server, 0, 0);
            }
            host.expect(0);
            if (server.sample() != null) throw new AssertionError("Disconnected guest still active");
        }
    }
}
