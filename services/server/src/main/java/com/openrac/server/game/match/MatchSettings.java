package com.openrac.server.game.match;

/**
 * The game settings a match started with, whatever the host changes afterwards.
 * @param map The map's level number.
 * @param mode The game mode.
 * @param rules The settings' rule word.
 * @param limit The score or captures to reach.
 * @param individual Whether everybody scores for themselves.
 */

public record MatchSettings(int map, int mode, int rules, int limit, boolean individual) {}
