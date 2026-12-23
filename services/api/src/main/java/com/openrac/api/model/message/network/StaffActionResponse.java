package com.openrac.api.model.message.network;

/**
 * Tells every open event stream that staff changed something.
 * @param action What was done.
 * @param target What it was done to.
 */

public record StaffActionResponse(String action, String target) {}
