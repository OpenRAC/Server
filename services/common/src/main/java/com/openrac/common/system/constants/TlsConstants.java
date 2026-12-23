package com.openrac.common.system.constants;

import com.openrac.common.system.Environment;

/**
 * TLS settings of every listener and of the link to the hub, read once from the environment.
 */

public class TlsConstants {
    public static final String PROTOCOL = "TLSv1.3";
    public static final int HANDSHAKE_SECONDS = 5; // From the connection to the end of the handshake.

    public static final String DIRECTORY = Environment.getString("TLS_DIRECTORY", "data/tls"); // One folder per service inside.
    public static final String CERTIFICATE = Environment.getString("TLS_CERT", ""); // Empty: the service makes its own.
    public static final String CERTIFICATE_KEY = Environment.getString("TLS_KEY", "");
    public static final String HUB_CERTIFICATE = Environment.getString("HUB_TLS_CERT", ""); // Empty: verify the hub's public name.
    public static final String NAMES = Environment.getString("TLS_NAMES", ""); // Extra names on a generated certificate.

    public static final boolean ALLOW_PLAIN = Environment.getBoolean("ALLOW_PLAIN", true); // Still take clients without TLS.
    public static final int MAX_HANDSHAKES = Environment.getInt("MAX_HANDSHAKES", 128); // Across the whole process.

    // The first two bytes of a TLS record that opens a handshake.
    public static final int HANDSHAKE_RECORD = 0x16;
    public static final int RECORD_MAJOR_VERSION = 0x03;

    // A generated certificate.
    public static final String CURVE = "secp256r1";
    public static final int SERIAL_BITS = 159; // Positive and under the 20 bytes X.509 allows.
    public static final int CERTIFICATE_DAYS = 3650;
}
