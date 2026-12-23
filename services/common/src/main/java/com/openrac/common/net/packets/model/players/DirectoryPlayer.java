package com.openrac.common.net.packets.model.players;

/**
 * One account of a memory hub. Passwords and password hashes never enter a directory response.
 * @param id The account.
 * @param name Its registered name.
 * @param playerKey Its public key, or empty.
 * @param created When it was registered, in Unix milliseconds.
 * @param login When it last signed in, in Unix milliseconds.
 */

public record DirectoryPlayer(long id, String name, String playerKey, long created, long login) {}
