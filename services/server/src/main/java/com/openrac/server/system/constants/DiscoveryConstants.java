package com.openrac.server.system.constants;

import com.openrac.common.system.Environment;

/**
 * What the launcher's server browser is told, and whether the server announces itself on the LAN.
 */

public final class DiscoveryConstants {
    public static final String SERVER_DESCRIPTION = Environment.getString("SERVER_DESCRIPTION", "").strip();
    public static final int SERVER_MODES = Math.clamp(Environment.getInt("SERVER_MODES", 7), 1, 7); // One bit per game mode.
    public static final String SERVER_RULES = Environment.getString("SERVER_RULES", "Respect other players. No cheating or harassment.");
    public static final String SERVER_PRIVACY = Environment.getString("SERVER_PRIVACY",
            "The operator sees your IP address, public player identity and game traffic. Ask the operator about retention and deletion.");
    public static final String SERVER_RECOMMENDS = Environment.getString("SERVER_RECOMMENDS", ""); // Comma separated addresses.
    public static final boolean LAN_ANNOUNCE = Environment.getBoolean("LAN_ANNOUNCE", false);

    // The answer to the launcher's status request.
    public static final int STATUS_VERSION = 1; // The operator's rules; newer launchers ask for the details.
    public static final int LISTED_CAPACITY = 32 * 64; // Players: every room of every size a hub lists.
    public static final int MAX_DESCRIPTION_BYTES = 192;
    public static final int MAX_POLICY_BYTES = 1024; // Of the rules, and of the privacy text.
    public static final int MAX_RECOMMENDATIONS = 8;
    public static final int MAX_ENDPOINT_LENGTH = 259; // A host name of 253 characters, a colon and a port.

    // The announcement on the local network, as DNS-SD over multicast DNS.
    public static final String MULTICAST_GROUP = "224.0.0.251";
    public static final int MULTICAST_PORT = 5353;
    public static final String LAN_SERVICE = "_openrac._tcp.local";
    public static final int RECORD_TTL_SECONDS = 120; // Announced again after half of it.
    public static final int LEGACY_TTL_SECONDS = 10; // For a query from another port, which keeps no cache.
    public static final int PACKET_TTL = 255; // The standard asks for it, so a router's copy stands out.
    public static final int MAX_QUERY_BYTES = 1500;
    public static final int MAX_ANSWER_BYTES = 1024;
    public static final int MAX_RECORD_BYTES = 128;
    public static final int DNS_HEADER_BYTES = 12;
    public static final int MAX_LABEL_LENGTH = 63;
    public static final int MAX_NAME_LENGTH = 253;
    public static final int RECEIVE_TIMEOUT_MS = 1_000;
    public static final int ANSWER_INTERVAL_MS = 50; // At most one answer in this time.
}
