package com.openrac.api.model.message.web;

import com.openrac.api.model.message.MessageResponse;

/**
 * The result of an account deletion.
 * @param status "deleted" or "launcher_required".
 * @param link The launcher link that finishes it, or null when already done.
 */

public record WebDeletionResponse(String status, String link) implements MessageResponse {}
