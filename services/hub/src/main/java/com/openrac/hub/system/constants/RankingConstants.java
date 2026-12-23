package com.openrac.hub.system.constants;

import com.openrac.common.system.Environment;

/**
 * Which signed results this hub ranks.
 */

public class RankingConstants {
    public static final long YOUNG_ACCOUNT_SECONDS = 7L * 86_400; // Beating a newer account earns fewer points.

    /**
     * @return The public keys whose results count, or blank for the local server's alone.
     */

    public static String getIssuers() {
        return Environment.getString("RESULT_ISSUERS", "");
    }
}
