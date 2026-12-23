package com.openrac.common.net.packets.model.social;

/**
 * One account recovery as staff see it. An approval count never reveals which friends are trustees.
 * @param account The account being recovered.
 * @param revision The revision an edit must name.
 * @param state Its state, by name.
 * @param method How it was started, by name.
 * @param approvals How many friends approved it.
 * @param readyAt When it may finish, or null.
 * @param vetoedAt When the holder stopped it, or null.
 * @param blockedUntil When another may start, or null.
 */

public record RecoverySummary(long account, long revision, String state, String method, int approvals, String readyAt, String vetoedAt, String blockedUntil) {}
