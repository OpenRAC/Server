package com.openrac.common.net.packets.model.web;

/**
 * What the API asks of the hub for a player on the website.
 * @param operation What to do.
 * @param account The authenticated account, never one the browser chose, zero for nobody.
 * @param peer The other account it is about, or zero.
 * @param value The operation's text, such as a name.
 * @param proof What entitles the caller to it, such as a session's digest.
 */

public record WebRequest(WebOperation operation, long account, long peer, String value, String proof) {}
