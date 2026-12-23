package com.openrac.server.system.constants;

/**
 * Invitations to a game and the directory of players online: how long one stands and how many may.
 */

public class InviteConstants {
    public static final int LIFETIME_SECONDS = 60;
    public static final int MAX_INVITATIONS = 4096; // Unanswered ones on the whole server.
    public static final int MAX_INVITATIONS_PER_PLAYER = 16;
    public static final int DIRECTORY_PAGE = 64;

    // Invitations one player sends: a burst, then the steady rate per second.
    public static final int INVITE_BURST = 3;
    public static final double INVITES_PER_SECOND = 1.0 / 20;
}
