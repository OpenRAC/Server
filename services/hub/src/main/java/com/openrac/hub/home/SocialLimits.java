package com.openrac.hub.home;

import io.netty.util.NetUtil;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

/** Budgets shared by all connections to this home. Calls run under its writer lock. */
public final class SocialLimits {
    public static final ScopedValue<String> SOURCE = ScopedValue.newInstance();
    private static final int CAP = 65_536;
    private final Map<String, ArrayDeque<Long>> buckets = new HashMap<>();
    private long swept;

    /** Charge both counters together after verifying the actor. */
    public void write(String root, long now) {
        take("write", root, SOURCE.orElse(""), now, 30);
    }

    void backup(String root, long now) {
        take("backup", root, SOURCE.orElse(""), now, 5);
    }

    void take(String type, String root, String address, long now, int limit) {
        byte[] ip = NetUtil.createByteArrayFromIpAddressString(address);
        String prefix = ip == null ? "local" : HexFormat.of().formatHex(ip, 0, Math.min(8, ip.length));
        if (now >= swept + 60) {
            buckets.values().removeIf(times -> times.isEmpty() || times.getLast() <= now - 60);
            swept = now;
        }
        ArrayDeque<Long> actor = bucket(type + "/key/" + root, now);
        ArrayDeque<Long> network = bucket(type + "/ip/" + prefix, now);
        ProfileStore.require(actor.size() < limit && network.size() < 4 * limit, "quota");
        actor.addLast(now);
        network.addLast(now);
    }

    private ArrayDeque<Long> bucket(String id, long now) {
        ProfileStore.require(buckets.size() < CAP || buckets.containsKey(id), "quota");
        ArrayDeque<Long> times = buckets.computeIfAbsent(id, ignored -> new ArrayDeque<>());
        while (!times.isEmpty() && times.getFirst() <= now - 60) times.removeFirst();
        return times;
    }
}
