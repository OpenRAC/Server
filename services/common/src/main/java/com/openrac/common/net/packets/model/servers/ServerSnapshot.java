package com.openrac.common.net.packets.model.servers;

import com.openrac.common.utils.Utils;

/**
 * One listed server. Registration data comes from the hub, independent of self-reported traffic.
 * @param id Its number in the hub's list.
 * @param name Its own name, or empty.
 * @param region Its region code.
 * @param host The address players reach it on.
 * @param port The port players reach it on.
 * @param version The version it runs.
 * @param capabilities The registration bits the hub acknowledged.
 * @param official Whether the hub verified it as official.
 * @param players How many players its last status counted.
 * @param rooms How many rooms its last status counted.
 * @param lastReport When its last report came, in Unix milliseconds.
 * @param report That report, or null before the first.
 */

public record ServerSnapshot(int id, String name, String region, String host, int port, String version, int capabilities, boolean official, int players,
                             int rooms, long lastReport, ServerReport report) {
    /**
     * @return The scope its staff roles and bans belong to, the same across registrations.
     */

    public String getScope() {
        return Utils.getScope(region, name, port);
    }
}
