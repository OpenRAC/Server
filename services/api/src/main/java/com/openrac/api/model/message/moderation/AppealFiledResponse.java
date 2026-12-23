package com.openrac.api.model.message.moderation;

import com.openrac.api.model.message.MessageResponse;

/**
 * An appeal an operator just transcribed.
 * @param id Its number.
 */

public record AppealFiledResponse(String id) implements MessageResponse {}
