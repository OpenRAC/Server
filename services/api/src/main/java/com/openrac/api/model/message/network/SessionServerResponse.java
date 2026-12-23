package com.openrac.api.model.message.network;

/**
 * The server a session is on.
 * @param serverName Its name.
 * @param platform What the player's machine runs, absent unless the player shares it.
 * @param input What it plays with, absent unless the player shares it.
 * @param scope The server's registration across restarts.
 * @param adminActions Whether staff can act there.
 */

public record SessionServerResponse(String serverName, String platform, String input, String scope, Boolean adminActions) {}
