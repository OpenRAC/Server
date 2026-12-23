package com.openrac.hub.system.constants;

/**
 * Limits of a player's social home: friends, invitations, presence and what a request may carry.
 */

public class SocialConstants {
    public static final String COMMAND_DOMAIN = "openrac-social-v1"; // Opens every command a device signs.
    public static final String ROUTE_DOMAIN = "openrac-route-v1"; // Opens a move the paper key signs.
    public static final String VAULT_DOMAIN = "openrac-private-home-store-v1"; // Signed only to derive the vault's key.

    public static final int VAULT_NONCE_BYTES = 12;
    public static final int VAULT_TAG_BITS = 128;

    // What one request may carry.
    public static final int MAX_REQUEST_LENGTH = 31_500;
    public static final int MAX_COMMAND_LENGTH = 4096;
    public static final int MAX_PROFILE_BYTES = 4096; // Profile, blob and backup together.
    public static final int MAX_ADDRESS_BOOK_BYTES = 4096; // The launcher's encrypted lists.
    public static final int MIN_ADDRESS_BOOK_BYTES = 41; // Nonce, one byte and authentication tag.
    public static final int MAX_PROOF_LENGTH = 24_000; // A carried friendship in Base64.
    public static final int CARRIED_FIELDS = 6; // Hub, time, invitation, acceptance and both certificates.
    public static final int MAX_ROUTE_LENGTH = 2048;
    public static final int MAX_RECEIPT_LENGTH = 4096; // A signed result in hex.
    public static final int MIN_RECEIPT_LENGTH = 129; // Longer than its signature alone.
    public static final int COMMAND_SECONDS = 90; // How far a read's clock may be off.
    public static final int MAX_ENDPOINTS = 3; // The primary home and two mirrors.
    public static final int MAX_VISITS = 32; // Friends one visit asks about.

    // One home.
    public static final int MAX_FRIENDS = 32;
    public static final int MAX_BLOCKS = 64;
    public static final int MAX_INVITATIONS = 16; // Received, and sent, per kind of list.
    public static final int INVITATION_SECONDS = 7 * 86_400;
    public static final int JOIN_SECONDS = 600; // An invitation into a running game.
    public static final int INVITATION_INTERVAL_MS = 5_000; // Between two invitations a player sends.

    // Requests per minute for one identity. Its network gets NETWORK_FACTOR times that.
    public static final int LIMIT_WINDOW_SECONDS = 60;
    public static final int WRITES_PER_MINUTE = 30;
    public static final int BACKUPS_PER_MINUTE = 5;
    public static final int NETWORK_FACTOR = 4;
    public static final int NETWORK_PREFIX_BYTES = 8; // A /64, or a whole IPv4 address.
    public static final int MAX_LIMITS = 65_536;

    // Presence is a lease that every poll renews.
    public static final int PRESENCE_SECONDS = 120;
    public static final int MAX_ACTIVITY_LENGTH = 40;
    public static final int MAX_ACTIVITY_SERVER_LENGTH = 256;
    public static final int MAX_ACTIVITY_LABEL_LENGTH = 16;
    public static final int CUSTOM_PLATFORM = 4; // The one platform that names itself.

    // Feature bits of a lookup.
    public static final int FEATURES = 5; // Homes and moves.
    public static final int FEATURE_RESULTS = 2; // When this hub ranks results.
    public static final int REQUEST_VERSION = 4; // Announced by the features request.

    public static final int MAX_PAGE = 101; // Rows an operator's page asks for, one more than it shows.
}
