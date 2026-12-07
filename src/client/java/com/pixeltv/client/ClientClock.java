package com.pixeltv.client;

import com.pixeltv.net.Payloads;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/**
 * Estimates the server's wall clock, NTP-style: ping the server, note the round trip, and keep
 * the sample with the smallest round trip (the most precise one). Video positions are computed
 * against this clock, which is how every player ends up on the same frame.
 */
public final class ClientClock {
    private static long offset = 0;          // serverMs - clientMs
    private static long bestRtt = Long.MAX_VALUE;
    private static long bestAt = 0;
    private static long lastPing = 0;
    private static boolean synced = false;

    public static long serverNow() {
        return System.currentTimeMillis() + offset;
    }

    public static boolean isSynced() {
        return synced;
    }

    /** Called every client tick while a TV is nearby. */
    public static void tick() {
        long now = System.currentTimeMillis();
        long interval = synced ? 5000 : 500;
        if (now - lastPing < interval) return;
        if (!ClientPlayNetworking.canSend(Payloads.ClockPingC2S.ID)) return;
        lastPing = now;
        ClientPlayNetworking.send(new Payloads.ClockPingC2S(now));
    }

    public static void onPong(long clientSent, long serverMs) {
        long now = System.currentTimeMillis();
        long rtt = now - clientSent;
        if (rtt < 0 || rtt > 10_000) return;
        // Old samples slowly lose their advantage so clock drift gets corrected over time.
        long age = now - bestAt;
        long effectiveBest = bestRtt == Long.MAX_VALUE ? Long.MAX_VALUE : bestRtt + age / 20_000;
        if (rtt <= effectiveBest || !synced) {
            offset = serverMs + rtt / 2 - now;
            bestRtt = rtt;
            bestAt = now;
            synced = true;
        }
    }

    public static void reset() {
        offset = 0;
        bestRtt = Long.MAX_VALUE;
        bestAt = 0;
        lastPing = 0;
        synced = false;
    }

    private ClientClock() { }
}
