package com.openrac.server.system.constants;

import com.openrac.common.system.Environment;

/**
 * The HTTP side-port the launcher uses.
 */

public final class HttpConstants {
    public static final int HTTP_PORT = Environment.getInt("HTTP_PORT", 7771); // The mod set store.
    public static final int HTTP_TIMEOUT_SECONDS = Environment.getInt("HTTP_TIMEOUT_SECONDS", 10); // Whole request, or closed.
    public static final int MAX_ADDRESSES = 10_000; // Addresses whose request rates are remembered.
    public static final int MAX_PORT = 65_535;
}
