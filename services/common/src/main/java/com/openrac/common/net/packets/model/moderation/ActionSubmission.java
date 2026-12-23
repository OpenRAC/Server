package com.openrac.common.net.packets.model.moderation;

/**
 * An action from a game, with the registration and scope the hub assigned it.
 * @param server The server's number in the hub's list.
 * @param scope The scope its staff roles and bans belong to.
 * @param action The action.
 */

public record ActionSubmission(int server, String scope, GameAction action) {}
