package com.openrac.api.model.message.staff;

import com.openrac.api.model.message.Unwrapped;

/**
 * One change of an account's role.
 * @param account The account.
 * @param actor Who changed it.
 * @param at When.
 * @param action grant or revoke.
 * @param role The new role, absent when it was revoked.
 * @param appointment The role's limits.
 */

public record StaffHistoryResponse(long account, String actor, String at, String action, String role, @Unwrapped AppointmentResponse appointment) {}
