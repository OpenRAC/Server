package com.openrac.api.model.message.players;

/**
 * One way an account played on one day.
 * @param disc The disc's code.
 * @param discName The disc's name.
 * @param version The game version.
 * @param modSet The mod set's code.
 * @param modSetName The mod set's name.
 * @param firstSeen When it was first seen like this.
 * @param lastSeen When it was last seen like this.
 */

public record ActivityResponse(String disc, String discName, String version, String modSet, String modSetName, String firstSeen, String lastSeen) {}
