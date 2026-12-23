package com.openrac.hub.social;

import io.netty.util.NetUtil;

import com.openrac.hub.model.Refusal;
import com.openrac.hub.system.constants.SocialConstants;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

/**
 * Budgets shared by all connections to this home. Calls run under its writer lock.
 */

public final class SocialLimits {
    public static final ScopedValue<String> SOURCE = ScopedValue.newInstance(); // The asking peer's address.

    private final Map<String, ArrayDeque<Long>> buckets = new HashMap<>();
    private long swept;

    /**
     * Takes one write from a device's budget and its network's.
     * @param root The verified identity or device.
     * @param now Epoch second.
     */

    public void takeWrite(String root, long now) {
        take("write", root, SOURCE.orElse(""), now, SocialConstants.WRITES_PER_MINUTE);
    }

    /**
     * Takes one write on behalf of the website.
     * @param root The verified identity.
     * @param address The browser's address, as the API saw it.
     * @param now Epoch second.
     */

    void takeWebsiteWrite(String root, String address, long now) {
        take("write", root, address, now, SocialConstants.WRITES_PER_MINUTE);
    }

    /**
     * Takes one read of a sealed password backup, so nobody collects them.
     * @param root The identity it belongs to.
     * @param now Epoch second.
     */

    void takeBackup(String root, long now) {
        take("backup", root, SOURCE.orElse(""), now, SocialConstants.BACKUPS_PER_MINUTE);
    }

    /**
     * Charges both counters together after the actor is verified.
     * @param type What is counted.
     * @param root The actor.
     * @param address Its network address, or empty.
     * @param now Epoch second.
     * @param limit The actor's budget per minute.
     */

    void take(String type, String root, String address, long now, int limit) {
        // Idle buckets are forgotten once per window.
        if (now >= swept + SocialConstants.LIMIT_WINDOW_SECONDS) {
            buckets.values().removeIf(times -> times.isEmpty() || times.getLast() <= now - SocialConstants.LIMIT_WINDOW_SECONDS);
            swept = now;
        }

        ArrayDeque<Long> actor = open(type + "/key/" + root, now);
        ArrayDeque<Long> network = open(type + "/ip/" + getNetwork(address), now);

        Refusal.QUOTA.unless(actor.size() < limit && network.size() < SocialConstants.NETWORK_FACTOR * limit);
        actor.addLast(now);
        network.addLast(now);
    }

    /**
     * @param id A counter.
     * @param now Epoch second.
     * @return When it was charged within the window.
     */

    private ArrayDeque<Long> open(String id, long now) {
        Refusal.QUOTA.unless(buckets.size() < SocialConstants.MAX_LIMITS || buckets.containsKey(id));
        ArrayDeque<Long> times = buckets.computeIfAbsent(id, ignored -> new ArrayDeque<>());

        while (!times.isEmpty() && times.getFirst() <= now - SocialConstants.LIMIT_WINDOW_SECONDS) times.removeFirst();

        return times;
    }

    /**
     * @param address An address, or empty.
     * @return The network it shares a budget with.
     */

    private static String getNetwork(String address) {
        byte[] bytes = NetUtil.createByteArrayFromIpAddressString(address);

        // Requests from inside the process have no address.
        return bytes == null ? "local" : HexFormat.of().formatHex(bytes, 0, Math.min(SocialConstants.NETWORK_PREFIX_BYTES, bytes.length));
    }
}
