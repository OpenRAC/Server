package com.openrac.api.model.auth;

/**
 * The operator behind a staff session.
 * @param id The account.
 * @param name Its name.
 * @param role Its staff role.
 * @param tokenHash The session it signed in with, hashed.
 */

public record StaffPrincipal(long id, String name, Role role, String tokenHash) {}
