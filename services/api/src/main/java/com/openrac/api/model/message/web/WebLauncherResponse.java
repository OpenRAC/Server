package com.openrac.api.model.message.web;

import com.openrac.api.model.message.MessageResponse;

/**
 * A launcher sign-in waiting for approval.
 * @param id The id the browser polls.
 * @param code The short code the launcher shows.
 * @param link The link that opens the launcher at the code.
 * @param pollToken The bearer token for polling, which only the site keeps.
 * @param expiresAt When the code ends.
 */

public record WebLauncherResponse(String id, String code, String link, String pollToken, String expiresAt) implements MessageResponse {}
