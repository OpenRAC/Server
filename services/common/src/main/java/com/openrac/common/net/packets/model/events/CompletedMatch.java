package com.openrac.common.net.packets.model.events;

import java.util.List;

/**
 * A match that ended. Its boundaries are captured even when both occur between heartbeats.
 * @param game The game family.
 * @param map The map, as the game numbers its levels.
 * @param mode The mode, as the game numbers its rule sets.
 * @param durationMillis How long it ran.
 * @param players Everybody who took part.
 */

public record CompletedMatch(String game, int map, int mode, long durationMillis, List<MatchParticipant> players) {}
