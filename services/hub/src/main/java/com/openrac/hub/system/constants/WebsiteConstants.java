package com.openrac.hub.system.constants;

/**
 * Limits of a browser sign-in that the launcher approves.
 */

public class WebsiteConstants {
    public static final String APPROVAL_DOMAIN = "openrac-web-v1"; // Opens the text the launcher signs.

    public static final int APPROVAL_SECONDS = 120; // A code on the website works this long.
    public static final int MAX_APPROVALS = 4096; // The oldest code makes room.
}
