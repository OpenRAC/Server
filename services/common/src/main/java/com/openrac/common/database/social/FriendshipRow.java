package com.openrac.common.database.social;

/**
 * One row of {@code legacy_friendships}: a confirmed pair from the old password accounts.
 * @param firstId The lower account id.
 * @param secondId The higher account id.
 */

public record FriendshipRow(long firstId, long secondId) {}
