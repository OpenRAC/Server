package com.openrac.server.net.api;

import io.netty.channel.Channel;

import com.openrac.api.model.LiveFeed.Line;
import com.openrac.server.game.session.Session;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Keeps one tap on every game connection. Used under the feed's lock. */

final class ChannelTaps {

    private static final String FRAME_DECODER = "frameDecoder"; // The pipeline's first game handler.

    private final Map<Channel, ChannelTap> taps = new HashMap<>();
    private final ByteCounter counter;
    private final Supplier<Consumer<Line>> reader;

    /**
     * Creates an empty set of taps.
     * @param counter Adds up the bytes of every connection.
     * @param reader Who reads chat now, or null when nobody does.
     */

    ChannelTaps(ByteCounter counter, Supplier<Consumer<Line>> reader) {
        this.counter = counter;
        this.reader = reader;
    }

    /**
     * Puts a tap on a player's connection, unless it has one.
     * @param session The player.
     * @param channel The player's connection.
     * @return Whether the connection carries game traffic.
     */

    boolean attach(Session session, Channel channel) {
        // A closed or unfinished pipeline has nothing to count.
        if (!channel.isActive() || channel.pipeline().get(FRAME_DECODER) == null) return false;

        taps.computeIfAbsent(channel, peer -> {
            ChannelTap tap = new ChannelTap(session, counter, reader);

            peer.pipeline().addBefore(FRAME_DECODER, null, tap);

            return tap;
        });

        return true;
    }

    /**
     * Removes the taps of every other connection.
     * @param active The connections that keep theirs.
     */

    void detachExcept(Set<Channel> active) {
        taps.entrySet().removeIf(entry -> {
            // A connection still in the game keeps its tap.
            if (active.contains(entry.getKey())) return false;

            detach(entry.getKey(), entry.getValue());

            return true;
        });
    }

    /**
     * Removes one tap on the connection's own event loop.
     * @param channel The connection.
     * @param tap Its tap.
     */

    private static void detach(Channel channel, ChannelTap tap) {
        // A stopping event loop takes no more tasks.
        if (channel.eventLoop().isShuttingDown()) return;

        channel.eventLoop().execute(() -> {
            // Netty may have already removed the handler during a disconnect.
            if (channel.pipeline().context(tap) != null) channel.pipeline().remove(tap);
        });
    }
}
