package com.openrac.api.model.message.web;

import com.openrac.api.model.message.MessageResponse;

/**
 * The state of a launcher sign-in.
 * @param status "pending", "expired" or "approved".
 * @param token The bearer token, or null before approval.
 * @param expiresAt When the session ends, or null before approval.
 */

public record WebLauncherPollResponse(String status, String token, String expiresAt) implements MessageResponse {}
