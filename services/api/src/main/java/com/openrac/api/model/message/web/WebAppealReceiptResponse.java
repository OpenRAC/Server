package com.openrac.api.model.message.web;

import com.openrac.api.model.message.MessageResponse;

/**
 * The number of an appeal that was just sent.
 * @param id The appeal.
 */

public record WebAppealReceiptResponse(String id) implements MessageResponse {}
