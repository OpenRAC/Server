package com.openrac.common.database.players;

import java.time.Instant;

/**
 * One login to the game with a password.
 * @param created When it began.
 * @param expires When its token stops working.
 */

public record LoginRow(Instant created, Instant expires) {}
