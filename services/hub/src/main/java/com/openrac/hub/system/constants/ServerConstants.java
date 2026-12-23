package com.openrac.hub.system.constants;

import com.openrac.common.system.Environment;
import com.openrac.common.system.constants.AdminConstants;

/**
 * Limits of the game servers the hub lists.
 */

public class ServerConstants {
    public static final String REGION_KEY = Environment.getString("REGION_KEY", ""); // Empty: any server may register.
    public static final int MAX_SERVERS = 32; // Fits the REGIONS count byte with room to spare.
    public static final int TIMEOUT_SECONDS = Environment.getInt("SERVER_TIMEOUT_SECONDS", 20); // Silence that drops a server.

    // One registration.
    public static final int MAX_HOST_LENGTH = 253; // The longest DNS name.
    public static final int MAX_VERSION_LENGTH = 32;
    public static final int MAX_CREDENTIAL_LENGTH = 256;

    // Extensions a server may negotiate. Only official servers moderate from a game.
    public static final int MODERATION_CAPABILITIES = AdminConstants.GAME_ACTIONS | AdminConstants.TRUST_SCORES;
    public static final int CAPABILITIES = MODERATION_CAPABILITIES | AdminConstants.TELEMETRY_V1 | AdminConstants.ACTIONS
            | AdminConstants.UI_DESCRIPTIONS | AdminConstants.SERVER_DETAILS | AdminConstants.NAME_SNAPSHOT;

    // A published menu's fields.
    public static final String MENU_FAMILY_PATTERN = "[A-Za-z0-9_-]{1,32}";
    public static final String MENU_SOURCE_PATTERN = "BUILTIN|FILE";
    public static final String MENU_VALIDATION_PATTERN = "VALID|INVALID";

    /**
     * @return The credential that marks an official region, or empty.
     */

    public static String getOfficialKey() {
        return Environment.getString("OFFICIAL_SERVER_KEY", "");
    }
}
