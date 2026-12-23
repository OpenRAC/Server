package com.openrac.api.model.message.social;

import com.openrac.api.model.message.MessageResponse;

/**
 * A player's request for a new key, without who may approve it.
 * @param account The account.
 * @param revision What a cancellation must name.
 * @param state How far it is.
 * @param method How it was asked for.
 * @param approvals How many friends agreed.
 * @param readyAt When it takes effect.
 * @param vetoedAt When the old key stopped it.
 * @param blockedUntil When it may be asked for again.
 */

public record RecoveryResponse(long account, long revision, String state, String method, int approvals, String readyAt, String vetoedAt,
                               String blockedUntil) implements MessageResponse {}
