package com.openrac.common.database.moderation;

import com.openrac.common.net.packets.model.moderation.Roles;

/**
 * A role that counts on one server only.
 * @param scope The server registration.
 * @param account The account.
 * @param role Its role there.
 */

public record ServerRoleRow(String scope, long account, Roles role) {}
