package com.openrac.common.database.stats;

/**
 * One row of {@code ladder_stats}: an account's values on one ladder.
 * @param family The game family.
 * @param type The game's ladder type.
 * @param stats The values.
 */

public record FamilyLadderRow(String family, int type, int[] stats) {}
