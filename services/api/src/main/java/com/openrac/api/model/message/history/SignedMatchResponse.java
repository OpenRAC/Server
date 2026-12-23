package com.openrac.api.model.message.history;

/**
 * What every list says about a signed match.
 * @param complete Whether it was played to the end.
 * @param game The game's code.
 * @param startedAt When it started.
 * @param map The map's number.
 * @param mode The mode's number.
 * @param winner The side that won, -1 for none.
 * @param players How many took part.
 */

public record SignedMatchResponse(boolean complete, String game, String startedAt, int map, int mode, int winner, int players) {}
