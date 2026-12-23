package com.openrac.server.system.constants;

import com.openrac.common.system.Environment;
import com.openrac.common.system.constants.CapabilityConstants;

/**
 * The game port and what one connection to it may do: the address and features it offers, how many
 * one address may open, the hello deadline, the write buffer and the strikes before it is closed.
 */

public class ConnectionConstants {
    public static final String HOST = Environment.getString("HOST", "0.0.0.0");
    public static final int PORT = Environment.getInt("PORT", 7770);

    // What the UDP offer says this server takes.
    public static final int FEATURES = CapabilityConstants.FEATURE_KICK | CapabilityConstants.FEATURE_RESUME | CapabilityConstants.FEATURE_ADVERT
            | CapabilityConstants.FEATURE_RELAY | CapabilityConstants.FEATURE_UI;

    // Households and LAN parties reconnect while old connections still count per address.
    public static final int MAX_CONNECTIONS_PER_ADDRESS = Environment.getInt("MAX_CONNECTIONS_PER_ADDRESS", 16);
    public static final int HELLO_TIMEOUT_SECONDS = Environment.getInt("HELLO_TIMEOUT_SECONDS", 10); // Hello within this, or closed.

    // A receiver's outbound buffer: past high it stops taking replaceable state.
    public static final int WRITE_LOW_WATER = Environment.getInt("WRITE_LOW_WATER", 65_536);
    public static final int WRITE_HIGH_WATER = Environment.getInt("WRITE_HIGH_WATER", 262_144);

    // Clock requests per connection: a burst, then the steady rate per second.
    public static final int TIME_BURST = Environment.getInt("TIME_BURST", 5);
    public static final int TIME_PER_SECOND = Environment.getInt("TIME_PER_SECOND", 2);

    // Reports and evidence samples per connection.
    public static final int REPORT_BURST = 48;
    public static final int REPORTS_PER_SECOND = 25;

    // Dropped packets a connection may run up before it is closed.
    public static final int STRIKE_BURST = Environment.getInt("STRIKE_BURST", 20);
    public static final int STRIKES_FORGIVEN_PER_SECOND = Environment.getInt("STRIKES_FORGIVEN_PER_SECOND", 1);

    public static final int DROP_LOG_SECONDS = Environment.getInt("DROP_LOG_SECONDS", 5); // Between a session's drop lines.
}
