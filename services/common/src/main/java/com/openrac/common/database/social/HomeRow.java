package com.openrac.common.database.social;

/**
 * One row of {@code social_home}: a sealed record of a player's home. Only the hub's key opens it.
 * @param slot What the record is, in the clear.
 * @param sealed Its encrypted contents.
 */

public record HomeRow(String slot, String sealed) {}
