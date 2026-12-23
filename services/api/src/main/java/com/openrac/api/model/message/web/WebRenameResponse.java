package com.openrac.api.model.message.web;

import com.openrac.api.model.message.MessageResponse;

/**
 * The result of a rename.
 * @param name The name in force.
 * @param link The launcher link that finishes it, or null when already done.
 */

public record WebRenameResponse(String name, String link) implements MessageResponse {}
