package com.openrac.api.net.http;

/**
 * What a caller presents before a route runs. The router checks it, so no controller does.
 */

public enum Access {
    OPEN, // Nothing. Runs without a transaction, an audit row or a hub refresh.
    STAFF_GUEST, // The administrative header only: the steps that lead to a session.
    STAFF, // A staff session, then the route's permission.
    WEBSITE_GUEST, // The website's origin on a change. Signing in, resetting, checking a name.
    WEBSITE_VISITOR, // As a guest, with the player's session when one is sent.
    WEBSITE_PLAYER; // The website's origin on a change, and a player's session.

    /**
     * @return Whether the website calls it for a player, rather than staff tools.
     */

    public boolean isWebsite() {
        return this == WEBSITE_GUEST || this == WEBSITE_VISITOR || this == WEBSITE_PLAYER;
    }

    /**
     * @return Whether the handler checks credentials itself.
     */

    public boolean isGuest() {
        return this == STAFF_GUEST || this == WEBSITE_GUEST;
    }
}
