package com.openrac.api;

import com.openrac.net.packets.model.Admin;

import java.util.List;
import java.util.function.Consumer;

/** Read-only bridge supplied by an embedded game server. No game or hub wire changes. */

public interface LiveFeed {
    /**
     * @param member Last authenticated registration sample.
     * @param server Registration being queried.
     * @return The corresponding local player card or null for another session.
     */

    Card card(Admin.Member member, Admin.Server server);

    /**
     * @param chat Direct delivery to authorized subscribers, null when nobody watches chat.
     * @return Current local speakers and the measured bytes since the last call.
     */

    Sample sample(Consumer<Line> chat);

    /** Stop observations when no consumer needs them. */

    void stop();

    /** Device labels reported by the player. */

    record Card(String platform, String input) {}

    /** A single accepted message. No history or replay id. */

    record Line(String name, String room, int channel, String text) {}

    /** Quantities are game transport payload bytes, excluding IP and TLS overhead. */

    record Sample(List<String> speakers, long incoming, long outgoing, boolean udp) {}
}
