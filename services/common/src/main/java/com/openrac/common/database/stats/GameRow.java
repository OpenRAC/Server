package com.openrac.common.database.stats;

import com.openrac.common.net.packets.model.party.GameResult;

/**
 * One row of {@code games}: a finished game a registered region reported.
 * @param id The game's number.
 * @param ended When it was reported, in Unix milliseconds.
 * @param region The region of the server that reported it.
 * @param server The name of that server.
 * @param result The scoreboard.
 */

public record GameRow(long id, long ended, String region, String server, GameResult result) {}
