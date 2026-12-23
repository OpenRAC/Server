package com.openrac.api.model.message.web;

import com.openrac.api.model.message.MessageResponse;

import java.util.List;

/**
 * A new session. The token and the codes are never shown again.
 * @param token The bearer token.
 * @param expiresAt When the session ends.
 * @param recoveryCodes The first recovery codes, or null outside registration.
 */

public record WebSessionResponse(String token, String expiresAt, List<String> recoveryCodes) implements MessageResponse {}
