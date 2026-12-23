package com.openrac.hub.servers;

import io.netty.channel.Channel;
import io.netty.channel.group.ChannelGroup;
import io.netty.channel.group.DefaultChannelGroup;
import io.netty.util.concurrent.GlobalEventExecutor;

import com.openrac.hub.Constants;
import com.openrac.hub.moderation.banlist.Eligibility;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.model.OutputBuffer;
import com.openrac.net.packets.out.RegionsPacket;
import com.openrac.net.packets.out.ServersPacket;
import com.openrac.net.packets.model.ServerDetails;
import com.openrac.utils.logger.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The hub's list of game servers. Servers register over their own connection, report their counts
 * on it every few seconds, and leave the list when it closes or goes quiet. Clients that watch the
 * list hear of each change as it happens.
 */

public class ServerController {
    // Kept in registration order, so the list reads the same every time.
    private static final Map<Integer, GameServer> servers = new LinkedHashMap<>();

    // Hidden registrations still receive policies and can become eligible later.
    private static final Map<GameServer, Long> published = new HashMap<>();
    private static final Map<GameServer, Offer> pending = new HashMap<>();

    // Closed channels leave the group on their own.
    private static final ChannelGroup browsers = new DefaultChannelGroup(GlobalEventExecutor.INSTANCE);
    private static final ChannelGroup watchers = new DefaultChannelGroup(GlobalEventExecutor.INSTANCE);

    private static int nextId = 1; // Under the class lock.

    /**
     * Lists a server that registered, and tells the watchers.
     * @param channel The server's connection.
     * @param region The code of the region players pick it by.
     * @param name Its own name, empty for none.
     * @param host The address players reach it on, empty for the hub's.
     * @param port Its game port.
     * @param players How many players it has.
     * @param now The time, as Clock.now().
     * @return The listed server, or null when the list is full.
     */

    public static synchronized GameServer add(Channel channel, String region, String name, String host, int port, int players, long now) {
        // The list is bounded like every other the hub sends.
        if (servers.size() >= Constants.MAX_SERVERS) return null;

        GameServer server = new GameServer(nextId++, channel, region, name, host, port, players, now);

        servers.put(server.getId(), server);
        // Official listings wait for TLS negotiation and a policy receipt.
        if (!Eligibility.required()) publish(server, Long.MAX_VALUE);

        // A server without a name is known by its region alone.
        String title = name.isEmpty() ? "" : " (" + name + ")";

        Log.info("Server " + server.getId() + title + " registered in region " + region + ".");

        return server;
    }

    /**
     * @param server The negotiated registration on its original channel.
     * @param request Unique admin request id.
     * @param deadline Last instant covered by any eligible subscription.
     * @param unchanged Whether the same policy was already sent.
     * @return The id requiring acknowledgement or zero for a regular broadcast.
     */

    public static synchronized int offerPolicy(GameServer server, int request, long deadline, boolean unchanged) {
        if (servers.get(server.getId()) != server) return 0;

        pending.remove(server);
        long now = System.currentTimeMillis();
        Admin.Server region = server.snapshot();
        if (!Eligibility.published(region.host(), region.port()) || deadline <= now || (server.getCapabilities() & Admin.ACTIONS) == 0) {
            withdraw(server);
            return 0;
        }
        // A 304 may extend freshness without changing any enforced rule.
        if (unchanged && published.getOrDefault(server, 0L) > now) {
            published.put(server, deadline);
            return 0;
        }
        withdraw(server);
        pending.put(server, new Offer(request, deadline));
        return request;
    }

    /**
     * @param server The region owning the authenticated channel.
     * @param result The receipt after applying a policy.
     * @return Whether this was an outstanding publication receipt.
     */

    public static synchronized boolean policyReply(GameServer server, Admin.Reply result) {
        Offer offer = pending.get(server);
        // An older reply cannot publish a replacement policy.
        if (offer == null || offer.request != result.request()) return false;

        pending.remove(server);
        if (offer.until > System.currentTimeMillis() && "OK".equals(result.result())) publish(server, offer.until);
        else Log.warning("BAN_LIST_POLICY_REJECTED server=" + server.getId() + " request=" + offer.request + ".");

        return true;
    }

    /** Announce each transition once, including eligibility restored after an outage. */

    private static void publish(GameServer server, long deadline) {
        published.put(server, deadline);
        watchers.writeAndFlush(new ServersPacket(Opcodes.Servers.ADDED, server.serialize()));
        browsers.writeAndFlush(new ServersPacket(Opcodes.Servers.ADDED, server.listing(true)));
        Log.info("SERVER_PUBLISHED server=" + server.getId() + ".");
    }

    /** Hidden servers never generate count updates or unmatched removals. */

    private static void withdraw(GameServer server) {
        if (published.remove(server) == null) return;

        watchers.writeAndFlush(new ServersPacket(server.getId()));
        browsers.writeAndFlush(new ServersPacket(server.getId()));
        Log.info("SERVER_WITHDRAWN server=" + server.getId() + ".");
    }

    /** The hub must also delist on expiry when the API is offline. */

    private static void expireListings() {
        long now = System.currentTimeMillis();
        for (GameServer server : servers.values())
            if (published.getOrDefault(server, Long.MAX_VALUE) <= now) withdraw(server);
    }

    /**
     * Takes a server's heartbeat, and tells the watchers when its counts changed.
     * @param server The server reporting.
     * @param players How many players it has now.
     * @param parties How many parties it runs now.
     * @param now The time, as Clock.now().
     */

    public static synchronized void status(GameServer server, int players, int parties, long now) {
        status(server, players, parties, now, null);
    }

    /** A changed admin count or capability also refreshes the extended browser. */
    public static synchronized void status(GameServer server, int players, int parties, long now, ServerDetails details) {
        // A status may still arrive after the sweep dropped the server.
        if (servers.get(server.getId()) != server) return;

        // Only a change is worth a packet to every watcher.
        boolean counts = server.setStatus(players, parties, now);
        boolean changed = server.updateDetails(details);
        if ((!counts && !changed) || !published.containsKey(server)) return;
        if (published.get(server) <= System.currentTimeMillis()) {
            withdraw(server);
            return;
        }
        if (counts) watchers.writeAndFlush(new ServersPacket(Opcodes.Servers.CHANGED, server.serializeCounts()));
        browsers.writeAndFlush(new ServersPacket(Opcodes.Servers.CHANGED, server.listing(false)));
    }

    /**
     * Takes a server off the list, and tells the watchers.
     * @param server The server leaving.
     */

    public static synchronized void remove(GameServer server) {
        // Closing after CLOSING, or after the sweep, removes it twice.
        if (servers.remove(server.getId()) == null) return;

        pending.remove(server);
        withdraw(server);

        Log.info("Server " + server.getId() + " left region " + server.getRegion() + ".");
    }

    /**
     * Drops every server that has been silent too long. A machine that dies closes nothing.
     * @param now The time, as Clock.now().
     */

    public static synchronized void sweep(long now) {
        expireListings();
        List<GameServer> silent = new ArrayList<>();

        for (GameServer server : servers.values()) {
            // Servers report every few seconds, so long silence means gone.
            if (server.getSilence(now) > Constants.SERVER_TIMEOUT_SECONDS * 1000L) silent.add(server);
        }

        for (GameServer server : silent) {
            Log.warning("Server " + server.getId() + " went quiet, dropping it.");

            remove(server);
            server.close();
        }
    }

    /**
     * Sends a client every listed server, then each change from now on.
     * @param channel The client's connection.
     */

    public static synchronized void watch(Channel channel) {
        watch(channel, false);
    }

    /** Keep the original snapshot and count frames exact for unextended watchers. */
    public static synchronized void watch(Channel channel, boolean extended) {
        expireListings();
        for (GameServer server : servers.values()) {
            if (!published.containsKey(server)) continue;
            channel.write(new ServersPacket(Opcodes.Servers.ADDED, extended ? server.listing(true) : server.serialize()));
        }

        channel.flush();

        // Under the lock, so no change slips between snapshot and notices.
        (extended ? watchers : browsers).remove(channel);
        (extended ? browsers : watchers).add(channel);
    }

    /**
     * @return The REGIONS answer: every listed server, as a region players can pick, then their names.
     */

    public static synchronized OutgoingPacket getRegionsPacket() {
        expireListings();
        OutputBuffer listing = new OutputBuffer();
        OutputBuffer names = new OutputBuffer();

        for (GameServer server : servers.values()) {
            if (!published.containsKey(server)) continue;

            listing.append(server.serializeRegion());
            names.writeString(server.getName());
        }

        return new RegionsPacket(published.size(), listing, names);
    }

    /** @return Registrations current at the start of an admin request. */

    public static synchronized List<GameServer> registered() {
        return List.copyOf(servers.values());
    }

    /**
     * @return How many servers are listed.
     */

    public static synchronized int getCount() {
        expireListings();
        return published.size();
    }

    /** Latest pending policy on one registration. */

    private record Offer(int request, long until) {}
}
