package com.openrac.common.database.stats;

/**
 * Where an account stands on a ladder.
 * @param position Its position from 1, or 0 when it is not on the ladder.
 * @param total How many accounts the ladder holds.
 */

public record LadderPosition(int position, int total) {}
