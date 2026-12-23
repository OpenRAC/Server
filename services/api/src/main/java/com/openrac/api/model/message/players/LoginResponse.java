package com.openrac.api.model.message.players;

/**
 * One login with a password.
 * @param created When it began.
 * @param expiresAt When its token stops working.
 */

public record LoginResponse(String created, String expiresAt) {}
