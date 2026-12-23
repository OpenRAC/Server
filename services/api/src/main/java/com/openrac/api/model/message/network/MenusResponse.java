package com.openrac.api.model.message.network;

import com.openrac.api.model.message.MessageResponse;

import java.util.List;

/**
 * The menus a server adds to its players' game.
 * @param server The server's registration.
 * @param state AVAILABLE, or UNSUPPORTED on an older server.
 * @param items One menu per game.
 * @param truncated Whether some did not fit.
 */

public record MenusResponse(int server, String state, List<MenuResponse> items, boolean truncated) implements MessageResponse {}
