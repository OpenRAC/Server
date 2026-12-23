package com.openrac.api.system.constants;

import com.openrac.common.system.Environment;

import java.util.Arrays;
import java.util.List;

/**
 * Where the API listens, and what one HTTP request may carry.
 */

public final class HttpConstants {
    public static final String BIND = Environment.getString("API_BIND", "127.0.0.1");
    public static final int PORT = Environment.getInt("API_PORT", 7180);
    public static final List<String> TRUSTED_PROXIES = Environment.getString("API_TRUSTED_PROXIES", "").lines()
            .flatMap(line -> Arrays.stream(line.split(","))).map(String::strip).filter(address -> !address.isEmpty()).toList();

    public static final int EVENT_LOOP_THREADS = 2;
    public static final int MAX_CONCURRENT_REQUESTS = 64; // The rest are told the service is busy.
    public static final int READ_TIMEOUT_SECONDS = 15;
    public static final int MAX_BODY_BYTES = 16_384;

    // Paths, as the contract in docs/api/openapi.yaml spells them.
    public static final String AUTH_PREFIX = "/v1/auth/";
    public static final String WEBSITE_PREFIX = "/v1/web/";
    public static final int WEBSITE_COLLECTION = 3; // The path segment after the prefix, such as players.
    public static final String PATH_PATTERN = "/v1(/[A-Za-z0-9_-]{1,128}){1,7}";

    public static final String ADMIN_HEADER = "X-OpenRAC-Admin";
    public static final String ADMIN_HEADER_VALUE = "1";
    public static final String FORWARDED_HEADER = "X-Forwarded-For";

    // Query filters and pages.
    public static final int MAX_FILTERS = 12;
    public static final int MAX_FILTER_LENGTH = 128;
    public static final int DEFAULT_PAGE_SIZE = 50;
    public static final int MAX_LIST_ITEMS = 32; // Bounds the work one body list causes.

    public static final int IPV4_NETWORK_BITS = 32;
    public static final int IPV6_NETWORK_BITS = 64; // One household holds a whole /64.
}
