package com.openrac.server.system.constants;

import com.openrac.common.system.Environment;

import java.time.Duration;

/**
 * Custom maps: whether the server offers any, where they come from, and what a download may take.
 */

public final class MapConstants {
    private static final int KIBIBYTE = 1024;
    private static final int MEBIBYTE = 1024 * KIBIBYTE;

    // As sizes are printed.
    public static final int BYTES_PER_KILOBYTE = 1_000;
    public static final int BYTES_PER_MEGABYTE = 1_000_000;

    public static final boolean CUSTOM_MAPS = Environment.getBoolean("CUSTOM_MAPS", false);
    public static final String MAPS_DIRECTORY = "maps"; // The owner's own files, beside the server.
    public static final String FILE_EXTENSION = ".openrac-map";

    public static final int MAP_MAX_BYTES = 32 * MEBIBYTE; // The game takes no larger file.

    // Files stay in memory, at most a quarter of what Java has.
    public static final long MAX_TOTAL_BYTES = Math.min(256L * MEBIBYTE, Runtime.getRuntime().maxMemory() / 4);

    // The signed list of planets, and the mod index's key.
    public static final String SITE_LIST = "https://git.openrac.dev/OpenRAC/openrac-mods/releases/download/index/maps.json";
    public static final String SITE_KEY = "RWTRyNhYd3ZmVD6D7bpwgx0gkbVzLreP78vnKxtLVJzQfzhag3JbX1Zc";
    public static final String SITE_COMMENT = "OpenRAC map index, serial "; // The trusted comment, before the serial.
    public static final int SITE_FORMAT = 1;

    public static final int SITE_SECONDS = 600; // Between two looks at the site.
    public static final Duration SITE_CONNECT_TIMEOUT = Duration.ofSeconds(10);
    public static final Duration SITE_TIMEOUT = Duration.ofMinutes(2); // For one file.
    public static final int MAX_LIST_BYTES = 16 * MEBIBYTE;
    public static final int MAX_SIGNATURE_BYTES = 4096;
    public static final long MAX_SITE_BYTES = MAX_TOTAL_BYTES / 2; // The rest is for the owner's own files.

    public static final int SCAN_SECONDS = 5; // Between two looks at the folder.
    public static final int START_LOOKS = 2; // Looks before the server says how many maps it has.
    public static final int MAX_LOGGED_NAME = 80; // Characters of a file name in the log.

    // Downloads at once, and the rate they share.
    public static final int MAP_DOWNLOADS = 8;
    public static final int MAP_DOWNLOADS_PER_ADDRESS = 4; // A household shares one address.
    public static final int MAP_DOWNLOAD_BYTES_PER_SECOND = 4096 * KIBIBYTE;
    public static final int RATE_BURST_BYTES = 262_144; // Goes out at once after a quiet moment.

    // Each player gets three large files, then one every ten minutes.
    public static final int BUDGET_FILES = 3;
    public static final int BUDGET_BYTES = BUDGET_FILES * MAP_MAX_BYTES;
    public static final int BUDGET_REFILL_SECONDS = 600;

    // A download that is slower than this loses its place.
    public static final int STALL_CHECK_SECONDS = 10;
    public static final int STALL_PIECES = 3;
    public static final int STALL_CHECKS = 3;
    public static final int MAX_DOWNLOAD_SECONDS = 600;

    // Room maps and progress per connection.
    public static final int REQUEST_BURST = 10;
    public static final int REQUESTS_PER_SECOND = 3;
}
