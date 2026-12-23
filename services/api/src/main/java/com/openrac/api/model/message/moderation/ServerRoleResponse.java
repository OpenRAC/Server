package com.openrac.api.model.message.moderation;

/**
 * A role that counts on one server only.
 * @param scope The server registration.
 * @param account The account.
 * @param role Its role there.
 */

public record ServerRoleResponse(String scope, long account, String role) {}
