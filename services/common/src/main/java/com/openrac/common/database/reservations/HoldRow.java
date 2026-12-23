package com.openrac.common.database.reservations;

/**
 * One row of {@code web_holds}: a website name let go, unavailable to others for the grace period.
 * @param name The released spelling.
 * @param accountId The account that held it, which may take it back.
 * @param until The first second anyone else may claim it.
 */

public record HoldRow(String name, long accountId, long until) {}
