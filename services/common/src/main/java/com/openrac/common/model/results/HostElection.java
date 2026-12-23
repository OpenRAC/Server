package com.openrac.common.model.results;

/**
 * One host election in a match's timeline.
 * @param epoch Its number. Each election follows the last by one.
 * @param client The console that hosted from then on.
 */

public record HostElection(int epoch, int client) {}
