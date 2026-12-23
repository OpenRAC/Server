package com.openrac.server.system.constants;

import com.openrac.common.system.Environment;

/**
 * The local replica of the hub's signed name directory: whose signature it trusts and its files.
 */

public class NameConstants {
    public static final String NAMES_HUB_KEY = Environment.getString("NAMES_HUB_KEY", ""); // Empty: no directory is followed.
    public static final String NAMES_SNAPSHOT = Environment.getString("NAMES_SNAPSHOT", ""); // Empty: the replica starts from the first page.
    public static final String NAMES_INDEX = Environment.getString("NAMES_INDEX", "names.mv");

    public static final int POLL_MINUTES = 10; // Between requests the hub did not prompt.
    public static final int REQUEST_TIMEOUT_SECONDS = 30; // An unanswered request may then be sent again.
}
