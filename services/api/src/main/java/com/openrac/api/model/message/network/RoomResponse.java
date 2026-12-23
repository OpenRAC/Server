package com.openrac.api.model.message.network;

import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.Unwrapped;
import com.openrac.api.model.message.history.EventResponse;
import com.openrac.common.net.packets.model.party.MatchState;

import java.util.List;

/**
 * One room.
 * @param id The server and the room's code.
 * @param adminActions Whether staff can act there.
 * @param server The server's registration.
 * @param code The code players join with.
 * @param state Whether the match has started.
 * @param name The host's description, or the code.
 * @param serverName The server's name.
 * @param game The game's code.
 * @param map The map's number.
 * @param mode The mode's number.
 * @param names The names of all three.
 * @param host The host's session.
 * @param hostName The host's name, absent while the room has none.
 * @param generation How many matches the room has seen.
 * @param since When the room opened.
 * @param settings What the host chose.
 * @param members Who is in it.
 * @param timeline What happened in it, absent in lists.
 */

public record RoomResponse(String id, boolean adminActions, int server, String code, MatchState state, String name, String serverName,
                           String game, int map, int mode, @Unwrapped GameNamesResponse names, int host, String hostName, int generation,
                           String since, Settings settings, List<SessionResponse> members, List<EventResponse> timeline) implements MessageResponse {
    /**
     * @param capacity The most players.
     * @param description The host's own words.
     * @param advert The game's packed settings.
     */

    public record Settings(int capacity, String description, String advert) {}
}
