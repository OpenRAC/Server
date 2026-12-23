package com.openrac.api.model.message.history;

import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.Unwrapped;
import com.openrac.api.model.message.network.GameNamesResponse;

import java.util.List;

/**
 * One finished match.
 * @param id Its number, with a prefix when nobody reported its scores.
 * @param endedAt When it ended.
 * @param game The game's code.
 * @param map The map's number.
 * @param mode The mode's number.
 * @param names The names of all three.
 * @param region The server's region.
 * @param server The server's name.
 * @param name The game's name in the lobby, absent without scores.
 * @param winningTeam The team that won, absent without scores.
 * @param duration How long it ran, in seconds.
 * @param players The scoreboard, or only who was there.
 * @param events What the server noticed meanwhile.
 */

public record MatchResponse(String id, String endedAt, String game, int map, int mode, @Unwrapped GameNamesResponse names, String region,
                            String server, String name, Integer winningTeam, long duration, List<?> players,
                            @Unwrapped MatchEventsResponse events) implements MessageResponse {}
