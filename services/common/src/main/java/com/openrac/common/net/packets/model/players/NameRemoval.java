package com.openrac.common.net.packets.model.players;

/**
 * An operator taking a name away. Both account and spelling must still match the selection.
 * @param account The account that holds the name.
 * @param name The name.
 * @param reason The public reason.
 */

public record NameRemoval(long account, String name, String reason) {}
