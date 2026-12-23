package com.openrac.api.model.message.staff;

import com.openrac.api.model.message.MessageResponse;

import java.util.List;

/**
 * A finished staff sign-in.
 * @param token The bearer for every further request. It is shown only here.
 * @param expiresAt When it stops working even in use.
 * @param recoveryCodes The codes a new authenticator comes with, empty otherwise.
 */

public record SessionTokenResponse(String token, String expiresAt, List<String> recoveryCodes) implements MessageResponse {}
