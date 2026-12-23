package com.openrac.server.net.api;

import io.netty.channel.Channel;

import com.openrac.api.model.LiveFeed;
import com.openrac.common.net.packets.model.servers.ServerMember;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.game.chat.PlayerCard;
import com.openrac.server.game.session.Session;
import com.openrac.server.game.session.SessionMetrics.Counter;
import com.openrac.server.system.constants.ConnectionConstants;
import com.openrac.server.system.constants.FeedConstants;
import com.openrac.server.system.constants.RegionConstants;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Shows an embedded API who speaks, what is said and how much traffic flows. It watches framed game
 * traffic without changing buffers, membership or telemetry counters. The API finds it by name.
 */

public final class LocalFeed implements LiveFeed {

    private final ByteCounter counter = new ByteCounter();
    private final Map<Integer, Long> voicePackets = new HashMap<>(); // The last count seen, by session id.

    private volatile Consumer<Line> chat; // Null while nobody watches chat.

    private final ChannelTaps taps = new ChannelTaps(counter, () -> chat);

    /**
     * Finds the player card behind a registration sample. Registration ids can overlap across
     * hubs, so only the exact local session counts.
     * @param member Last authenticated registration sample.
     * @param server Registration being queried.
     * @return The card's labels, or null for another session.
     */

    @Override
    public Card card(ServerMember member, ServerSnapshot server) {
        // Another server's players are not known here.
        if (!isThisServer(server)) return null;

        Session session = SessionController.get(member.session());

        // The same id in another room or account is another player.
        if (session == null || session.getMetrics().getSince() != member.since() || session.getAccountId() != member.account()) return null;

        PlayerCard card = session.getCard();

        // Not every player sends a card.
        if (card == null) return null;
        // The player chose not to share it.
        if (!card.visible()) return new Card(FeedConstants.HIDDEN, FeedConstants.HIDDEN);

        String platform = card.platform() == FeedConstants.OTHER_PLATFORM ? card.label() : FeedConstants.PLATFORMS.get(card.platform());

        return new Card(platform, FeedConstants.INPUTS.get(card.input()));
    }

    /**
     * Reads who spoke and how many bytes flowed since the last call. Speech shows in the existing
     * voice counters, so no voice packet is opened.
     * @param chat Direct delivery to authorized subscribers, null when nobody watches chat.
     * @return Current local speakers and the measured bytes.
     */

    @Override
    public synchronized Sample sample(Consumer<Line> chat) {
        this.chat = chat;

        Set<Channel> active = new HashSet<>();
        Set<Integer> present = new HashSet<>();
        List<String> speakers = new ArrayList<>();

        for (Session session : SessionController.getSessions()) {
            // A held seat carries no traffic.
            if (session.isAway()) continue;

            Channel channel = session.getChannel();

            present.add(session.getId());

            // Only a counter that moved means speech.
            if (hasSpoken(session)) speakers.add(session.getName());
            // A connection without game traffic loses its tap.
            if (taps.attach(session, channel)) active.add(channel);
        }

        voicePackets.keySet().retainAll(present);
        taps.detachExcept(active);

        DatagramTraffic socket = DatagramFeed.getCurrent();

        counter.addDatagrams(socket);

        return new Sample(List.copyOf(speakers), counter.takeIncoming(), counter.takeOutgoing(), socket != null);
    }

    /**
     * Stops watching and removes the taps, even from connections that outlive the API.
     */

    @Override
    public synchronized void stop() {
        chat = null;
        voicePackets.clear();
        taps.detachExcept(Set.of());
        counter.clear();
    }

    /**
     * Compares a player's voice counter with the last sample.
     * @param session The player.
     * @return Whether voice was accepted since then. False for the first sample.
     */

    private boolean hasSpoken(Session session) {
        long count = session.getMetrics().getCount(Counter.VOICE);
        Long last = voicePackets.put(session.getId(), count);

        return last != null && count > last;
    }

    /**
     * @param server A registration.
     * @return Whether it is this process's own.
     */

    private static boolean isThisServer(ServerSnapshot server) {
        return server.port() == ConnectionConstants.PORT && server.region().equals(RegionConstants.REGION.name())
                && server.name().equals(RegionConstants.SERVER_NAME);
    }
}
