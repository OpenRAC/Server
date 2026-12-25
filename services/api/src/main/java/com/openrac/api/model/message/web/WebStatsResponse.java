package com.openrac.api.model.message.web;

import com.openrac.api.model.message.MessageResponse;

/**
 * A player's totals on every board of Up Your Arsenal, with those of Deadlocked beside them.
 * @param overall All modes together.
 * @param siege Siege only.
 * @param ctf Capture the Flag only.
 * @param deathmatch Deathmatch only.
 * @param deadlocked Every board of Deadlocked.
 */

public record WebStatsResponse(WebScoreResponse overall, WebScoreResponse siege, WebScoreResponse ctf,
                               WebScoreResponse deathmatch, WebDeadlockedStatsResponse deadlocked) implements MessageResponse {}
