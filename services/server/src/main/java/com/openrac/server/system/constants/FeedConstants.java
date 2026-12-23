package com.openrac.server.system.constants;

import java.util.List;

/**
 * The live feed an embedded API reads: chat echo sizes and the names of the devices.
 */

public final class FeedConstants {
    // A chat echo, from an empty legacy line to a full CHAT2.
    public static final int MIN_CHAT_ECHO_BYTES = 7;
    public static final int MAX_CHAT_ECHO_BYTES = 11 + ChatConstants.MAX_CHAT_LENGTH;

    // By a player card's numbers. Platform 4 carries its own label.
    public static final int OTHER_PLATFORM = 4;
    public static final List<String> PLATFORMS = List.of("Windows", "Linux", "macOS", "Android");
    public static final List<String> INPUTS = List.of("Xbox", "PlayStation", "Switch", "Controller", "Keyboard + mouse", "Touch");
    public static final String HIDDEN = "Hidden";
}
