package com.openrac.common.database.players;

/**
 * One way an account played on one UTC day.
 * @param account The account.
 * @param day The day's start, in milliseconds since 1970.
 * @param disc The disc it played from.
 * @param version Its game version.
 * @param modSet Its mod set.
 * @param firstSeen When it was first seen like this.
 * @param lastSeen When it was last seen like this.
 */

public record PlayerActivityRow(long account, long day, String disc, String version, String modSet, long firstSeen, long lastSeen) {}
