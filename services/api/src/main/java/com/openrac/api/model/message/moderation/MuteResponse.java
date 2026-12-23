package com.openrac.api.model.message.moderation;

import com.openrac.api.model.message.MessageResponse;

/**
 * A new mute.
 * @param id Its number, which an appeal names.
 * @param expiresAt When it ends.
 */

public record MuteResponse(String id, String expiresAt) implements MessageResponse {}
