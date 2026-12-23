package com.openrac.api.model.message.web;

import com.openrac.api.model.message.MessageResponse;

/**
 * The caller's own clan.
 * @param clan The clan, or null when in none.
 */

public record WebMembershipResponse(WebClanResponse clan) implements MessageResponse {}
