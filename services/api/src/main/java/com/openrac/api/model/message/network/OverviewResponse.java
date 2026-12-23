package com.openrac.api.model.message.network;

import com.openrac.api.model.message.MessageResponse;

import java.util.List;
import java.util.Map;

/**
 * The network at a glance.
 * @param playersOnline Players in the lobby and on every server.
 * @param playersByGame The same, by game.
 * @param playersByDisc The same, by disc.
 * @param names Names for both kinds of codes.
 * @param roomsByState Rooms, by whether they started.
 * @param matchesInProgress Rooms that started.
 * @param serversUp Registered servers.
 * @param serversDown Servers that vanished since the hub started.
 * @param hub UP or DOWN.
 * @param errorsPerMinute Refusals, crashes and failed checks lately.
 * @param alerts What needs a look.
 */

public record OverviewResponse(int playersOnline, Map<String, Integer> playersByGame, Map<String, Integer> playersByDisc, Names names,
                               Map<String, Integer> roomsByState, int matchesInProgress, int serversUp, int serversDown, String hub,
                               double errorsPerMinute, List<String> alerts) implements MessageResponse {
    /**
     * @param games Names by game code.
     * @param discs Names by disc code.
     */

    public record Names(Map<String, String> games, Map<String, String> discs) {}
}
