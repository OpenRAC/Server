package com.openrac.hub.controllers;

import io.netty.channel.Channel;

import com.openrac.common.moderation.Eligibility;
import com.openrac.common.net.packets.model.servers.ServerDetails;
import com.openrac.common.utils.logger.Log;
import com.openrac.hub.model.GameServer;
import com.openrac.hub.system.constants.ServerConstants;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Keeps the registered game servers. Servers register over their own connection, report their counts
 * on it every few seconds, and leave when it closes or goes quiet. What players see of them is the
 * {@link ListingController}'s, whose lock is always taken after this one.
 */

public final class ServerController {
    // Kept in registration order, so the list reads the same every time.
    private static final Map<Integer, GameServer> servers = new LinkedHashMap<>();

    private static int nextId = 1; // Under the class lock.

    private ServerController() {}

    /**
     * Takes a server that registered, and lists it unless an official hub must hear from it first.
     * @param channel The server's connection.
     * @param region The code of the region players pick it by.
     * @param name Its own name, empty for none.
     * @param host The address players reach it on, empty for the hub's.
     * @param port Its game port.
     * @param players How many players it has.
     * @param now The time, as Clock.now().
     * @return The registered server, or null when the list is full.
     */

    public static synchronized GameServer add(Channel channel, String region, String name, String host, int port, int players, long now) {
        // The list is bounded like every other the hub sends.
        if (servers.size() >= ServerConstants.MAX_SERVERS) return null;

        GameServer server = new GameServer(nextId++, channel, region, name, host, port, players, now);

        servers.put(server.getId(), server);

        // Official listings wait for TLS negotiation and a policy receipt.
        if (!Eligibility.isRequired()) ListingController.publish(server, Long.MAX_VALUE);

        // A server without a name is known by its region alone.
        String title = name.isEmpty() ? "" : " (" + name + ")";

        Log.info("Server " + server.getId() + title + " registered in region " + region + ".");

        return server;
    }

    /**
     * Offers a region a policy whose acknowledgement lists it.
     * @param server The negotiated registration on its original channel.
     * @param request A unique request id.
     * @param deadline The last instant covered by any eligible subscription.
     * @param unchanged Whether the same policy was already sent.
     * @return The id requiring acknowledgement, or zero for a regular broadcast.
     */

    public static synchronized int offerPolicy(GameServer server, int request, long deadline, boolean unchanged) {
        // It may have left while the policy was loading.
        return isRegistered(server) ? ListingController.offerPolicy(server, request, deadline, unchanged) : 0;
    }

    /**
     * Takes a server's heartbeat, and tells the watchers when its counts changed.
     * @param server The server reporting.
     * @param players How many players it has now.
     * @param parties How many parties it runs now.
     * @param now The time, as Clock.now().
     * @param details Its public details, or null from a server that sends none.
     */

    public static synchronized void updateStatus(GameServer server, int players, int parties, long now, ServerDetails details) {
        // A status may still arrive after the sweep dropped the server.
        if (!isRegistered(server)) return;

        boolean counted = server.setStatus(players, parties, now);
        boolean described = server.setDetails(details);

        // Only a change is worth a packet to every watcher.
        if (counted || described) ListingController.announceChange(server, counted);
    }

    /**
     * Takes a server off the list, and tells the watchers.
     * @param server The server leaving.
     */

    public static synchronized void remove(GameServer server) {
        // Closing after CLOSING, or after the sweep, removes it twice.
        if (servers.remove(server.getId()) == null) return;

        ListingController.remove(server);

        Log.info("Server " + server.getId() + " left region " + server.getRegion() + ".");
    }

    /**
     * Drops every server that has been silent too long. A machine that dies closes nothing.
     * @param now The time, as Clock.now().
     */

    public static synchronized void sweep(long now) {
        ListingController.expire();

        // Servers report every few seconds, so long silence means gone.
        for (GameServer server : getServers()) {
            if (server.getSilence(now) <= ServerConstants.TIMEOUT_SECONDS * 1000L) continue;

            Log.warning("Server " + server.getId() + " went quiet, dropping it.");

            remove(server);
            server.close();
        }
    }

    /**
     * @param id An id in the hub's list.
     * @return That server, or null once it left.
     */

    static synchronized GameServer find(int id) {
        return servers.get(id);
    }

    /**
     * @return Every current registration, in the order they came.
     */

    public static synchronized List<GameServer> getServers() {
        return List.copyOf(servers.values());
    }

    /**
     * @param server A registration.
     * @return Whether it is still current.
     */

    private static boolean isRegistered(GameServer server) {
        return servers.get(server.getId()) == server;
    }
}
