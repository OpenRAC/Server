package com.openrac.api.model.message.web;

import com.openrac.api.model.message.MessageResponse;

import java.util.List;

/**
 * A finished game and the players the reader may see.
 * @param id The game.
 * @param game Which game was played, such as "rac4".
 * @param endedAt When it ended.
 * @param map The map's number.
 * @param mapName The map's name.
 * @param mode The mode's number.
 * @param modeName The mode's name.
 * @param duration How long it ran, in seconds.
 * @param players The visible lines of its scoreboard.
 */

public record WebMatchResponse(String id, String game, String endedAt, int map, String mapName, int mode, String modeName, int duration,
                               List<WebMatchPlayerResponse> players) implements MessageResponse {}
