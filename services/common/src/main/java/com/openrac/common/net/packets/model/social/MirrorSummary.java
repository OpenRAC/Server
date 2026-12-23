package com.openrac.common.net.packets.model.social;

/**
 * How one mirror of the social homes is doing.
 * @param id A stable digest of the configured destination.
 * @param state Its state, by name.
 * @param pending Updates that wait to be sent.
 * @param lastAttempt When one was last sent, or null.
 * @param lastSuccess When one last arrived, or null.
 * @param failures Attempts that failed since then.
 */

public record MirrorSummary(String id, String state, int pending, String lastAttempt, String lastSuccess, int failures) {}
