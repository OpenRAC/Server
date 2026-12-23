package com.openrac.api.model;

import com.openrac.common.net.packets.model.servers.ServerMember;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;

import java.util.List;
import java.util.function.Consumer;

/**
 * What a game server in the same process shows staff and never sends to the hub: who is talking, how
 * much traffic flows, and live chat. The server provides it as a service.
 */

public interface LiveFeed {
    /**
     * @param member A player, as the hub reported it.
     * @param server The server it plays on.
     * @return What the player shares about its machine, or null when it plays elsewhere.
     */

    Card card(ServerMember member, ServerSnapshot server);

    /**
     * @param chat Takes each new message, or null when nobody watches chat.
     * @return Who talks now, and the bytes moved since the last call.
     */

    Sample sample(Consumer<Line> chat);

    /**
     * Stops watching. The next sample starts again.
     */

    void stop();

    /**
     * What a player shares about its machine.
     * @param platform What it runs.
     * @param input What it plays with.
     */

    record Card(String platform, String input) {}

    /**
     * One accepted chat message. It is passed on once and never kept.
     * @param name The sender's name.
     * @param room The room's code.
     * @param channel City, game or team, from zero.
     * @param text The message.
     */

    record Line(String name, String room, int channel, String text) {}

    /**
     * What happened since the last sample. Bytes leave out the network's own headers.
     * @param speakers Who is talking.
     * @param incoming Bytes from players.
     * @param outgoing Bytes to players.
     * @param udp Whether datagrams are counted too.
     */

    record Sample(List<String> speakers, long incoming, long outgoing, boolean udp) {}
}
