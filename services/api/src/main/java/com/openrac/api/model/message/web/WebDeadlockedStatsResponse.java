package com.openrac.api.model.message.web;

/**
 * A player's totals on every board of Deadlocked.
 * @param overall All modes together.
 * @param conquest Conquest only.
 * @param ctf Capture the Flag only.
 * @param deathmatch Deathmatch only.
 * @param kingOfTheHill King of the Hill only.
 * @param juggernaut Juggernaut only.
 */

public record WebDeadlockedStatsResponse(WebScoreResponse overall, WebScoreResponse conquest, WebScoreResponse ctf, WebScoreResponse deathmatch,
                                         WebScoreResponse kingOfTheHill, WebScoreResponse juggernaut) {}
