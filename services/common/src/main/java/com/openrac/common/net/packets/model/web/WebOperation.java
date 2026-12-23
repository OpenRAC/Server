package com.openrac.common.net.packets.model.web;

/**
 * What the API may ask of the hub for a player signed in on the website.
 */

public enum WebOperation {
    CHECK, // Whether a name is free.
    REGISTER,
    RENAME,
    DELETE,
    PASSWORD, // A changed password's verifier.
    START, // Open a sign-in by launcher.
    POLL, // Whether the launcher approved it.
    HOME, // The player's devices, friends and blocks.
    CLANS, // Public clan rosters.
    INVITE,
    ACCEPT,
    REMOVE,
    UNBLOCK,
    LEAVE,
    SIGNED_IN, // Record a verified login.
    RETAIN // Protect a name until the next policy arrives.
}
