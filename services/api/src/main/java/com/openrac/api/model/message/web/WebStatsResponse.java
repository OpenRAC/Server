package com.openrac.api.model.message.web;

import com.openrac.api.model.message.MessageResponse;

/**
 * A player's totals on every board.
 * @param overall All modes together.
 * @param siege Siege only.
 * @param ctf Capture the Flag only.
 * @param deathmatch Deathmatch only.
 */

public record WebStatsResponse(WebScoreResponse overall, WebScoreResponse siege, WebScoreResponse ctf,
                               WebScoreResponse deathmatch) implements MessageResponse {}
