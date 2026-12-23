package com.openrac.api.model.message.players;

/**
 * An account's public identity.
 * @param id The account's number.
 * @param username Its name.
 * @param playerKey Its public key, absent for a password account.
 * @param fingerprint A short stand-in for the key, absent with it.
 * @param created When it was registered.
 * @param lastSeen When it last played, absent when it never has.
 */

public record PlayerResponse(long id, String username, String playerKey, String fingerprint, String created, String lastSeen) {}
