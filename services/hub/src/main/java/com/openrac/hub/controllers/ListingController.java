package com.openrac.hub.controllers;

import io.netty.channel.Channel;
import io.netty.channel.group.ChannelGroup;
import io.netty.channel.group.DefaultChannelGroup;
import io.netty.util.concurrent.GlobalEventExecutor;

import com.openrac.common.moderation.Eligibility;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.model.admin.AdminReply;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;
import com.openrac.common.net.packets.out.RegionsPacket;
import com.openrac.common.net.packets.out.ServersPacket;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.hub.model.GameServer;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Decides which game servers players see, and tells every client that watches the list of each change
 * as it happens. It never calls back into the {@link ServerController}, whose lock may be held.
 */

public final class ListingController {
    // Hidden registrations still receive policies and can become eligible later.
    private static final Map<GameServer, Long> listed = new TreeMap<>(Comparator.comparingInt(GameServer::getId)); // Until when, in Unix milliseconds.
    private static final Map<GameServer, PolicyOffer> offers = new HashMap<>();

    // Closed channels leave the group on their own.
    private static final ChannelGroup browsers = new DefaultChannelGroup(GlobalEventExecutor.INSTANCE); // They read each server's details too.
    private static final ChannelGroup watchers = new DefaultChannelGroup(GlobalEventExecutor.INSTANCE);

    private ListingController() {}

    /**
     * Lists a server. Each transition is announced once, including one restored after an outage.
     * @param server The server.
     * @param deadline Until when, in Unix milliseconds.
     */

    static synchronized void publish(GameServer server, long deadline) {
        listed.put(server, deadline);
        watchers.writeAndFlush(new ServersPacket(Opcodes.Servers.ADDED, server.serialize()));
        browsers.writeAndFlush(new ServersPacket(Opcodes.Servers.ADDED, server.serializeListing()));
        Log.info("SERVER_PUBLISHED server=" + server.getId() + ".");
    }

    /**
     * Hides a server. A hidden one never generates count updates or unmatched removals.
     * @param server The server.
     */

    private static void withdraw(GameServer server) {
        // Watchers never saw it.
        if (listed.remove(server) == null) return;

        watchers.writeAndFlush(new ServersPacket(server.getId()));
        browsers.writeAndFlush(new ServersPacket(server.getId()));
        Log.info("SERVER_WITHDRAWN server=" + server.getId() + ".");
    }

    /**
     * Hides the servers whose ban lists ran out. This happens even when the API is offline.
     */

    static synchronized void expire() {
        long now = System.currentTimeMillis();

        for (GameServer server : List.copyOf(listed.keySet())) {
            // Most hubs list a server for as long as it stays.
            if (listed.get(server) <= now) withdraw(server);
        }
    }

    /**
     * Offers a region a policy whose acknowledgement lists it.
     * @param server The negotiated registration.
     * @param request A unique request id.
     * @param deadline The last instant covered by any eligible subscription.
     * @param unchanged Whether the same policy was already sent.
     * @return The id requiring acknowledgement, or zero for a regular broadcast.
     */

    static synchronized int offerPolicy(GameServer server, int request, long deadline, boolean unchanged) {
        long now = System.currentTimeMillis();
        ServerSnapshot region = server.createSnapshot();

        offers.remove(server);

        // An official hub lists only regions that enforce a fresh list.
        if (!Eligibility.hasDeletionPolicy(region.host(), region.port()) || deadline <= now || !server.hasCapability(AdminConstants.ACTIONS)) {
            withdraw(server);
            return 0;
        }

        // A 304 may extend freshness without changing any enforced rule.
        if (unchanged && listed.getOrDefault(server, 0L) > now) {
            listed.put(server, deadline);
            return 0;
        }

        withdraw(server);
        offers.put(server, new PolicyOffer(request, deadline));

        return request;
    }

    /**
     * Lists a region that applied its policy.
     * @param server The region owning the authenticated channel.
     * @param result The receipt after applying a policy.
     * @return Whether this was an outstanding publication receipt.
     */

    static synchronized boolean acceptPolicy(GameServer server, AdminReply result) {
        PolicyOffer offer = offers.get(server);

        // An older reply cannot publish a replacement policy.
        if (offer == null || offer.request != result.request()) return false;

        offers.remove(server);

        // The deadline may have passed while the region was applying it.
        if (offer.deadline > System.currentTimeMillis() && "OK".equals(result.result())) publish(server, offer.deadline);
        else Log.warning("BAN_LIST_POLICY_REJECTED server=" + server.getId() + " request=" + offer.request + ".");

        return true;
    }

    /**
     * Tells the watchers what a server's heartbeat changed.
     * @param server The server.
     * @param counted Whether its counts changed, which every watcher shows.
     */

    static synchronized void announceChange(GameServer server, boolean counted) {
        // Nobody watches a hidden server.
        if (!listed.containsKey(server)) return;

        // The sweep has not come round to it yet.
        if (listed.get(server) <= System.currentTimeMillis()) {
            withdraw(server);
            return;
        }

        // The original frame carries the counts alone.
        if (counted) watchers.writeAndFlush(new ServersPacket(Opcodes.Servers.CHANGED, server.serializeCounts()));

        browsers.writeAndFlush(new ServersPacket(Opcodes.Servers.CHANGED, server.serializeChange()));
    }

    /**
     * Forgets a server that left.
     * @param server The server.
     */

    static synchronized void remove(GameServer server) {
        offers.remove(server);
        withdraw(server);
    }

    /**
     * Sends a client every listed server, then each change from now on.
     * @param channel The client's connection.
     * @param extended Whether it reads each server's details too. The original frames stay exact for one that does not.
     */

    public static synchronized void watch(Channel channel, boolean extended) {
        expire();

        for (GameServer server : listed.keySet())
            channel.write(new ServersPacket(Opcodes.Servers.ADDED, extended ? server.serializeListing() : server.serialize()));

        channel.flush();

        // Under the lock, so no change slips between snapshot and notices.
        (extended ? watchers : browsers).remove(channel);
        (extended ? browsers : watchers).add(channel);
    }

    /**
     * @return The REGIONS answer: every listed server, as a region players can pick, then their names.
     */

    public static synchronized OutgoingPacket createRegionsPacket() {
        OutputBuffer regions = new OutputBuffer();
        OutputBuffer names = new OutputBuffer();

        expire();

        for (GameServer server : listed.keySet()) {
            regions.append(server.serializeRegion());
            names.writeString(server.getName());
        }

        return new RegionsPacket(listed.size(), regions, names);
    }

    /**
     * @return How many servers are listed.
     */

    public static synchronized int getCount() {
        expire();

        return listed.size();
    }

    /**
     * The latest policy sent to a region that has not answered yet.
     * @param request Its request id.
     * @param deadline Until when the answer lists the region.
     */

    private record PolicyOffer(int request, long deadline) {}
}
