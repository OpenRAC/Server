package com.openrac.common.net.packets.model.admin;

/**
 * A region acknowledging a specific operation on the same connection.
 * @param request The operation's number.
 * @param result OK, or a safe error code.
 */

public record AdminReply(int request, String result) {}
