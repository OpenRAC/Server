package com.openrac.hub.system.constants;

import com.openrac.common.system.Environment;

/**
 * The private link of the API and of reporting game servers.
 */

public class AdminLinkConstants {
    // Frames and whole reports of one link, at once and per second.
    public static final int FRAGMENT_BURST = 48;
    public static final int FRAGMENTS_PER_SECOND = 24;
    public static final int REPORT_BURST = 2;
    public static final int REPORTS_PER_SECOND = 1;

    public static final int KEY_LENGTH = 64; // Hex digits of an administrator's public key.

    // One inflated request.
    public static final int MAX_QUERY_BYTES = 1024;
    public static final int MAX_WEBSITE_QUERY_BYTES = 2048;

    public static final int COMMAND_TIMEOUT_SECONDS = 3; // How long a server has to acknowledge a command.

    /**
     * @return The public keys that may open an administrative link.
     */

    public static String[] getAdministratorKeys() {
        return Environment.getString("ADMIN_KEYS", "").split(",");
    }
}
