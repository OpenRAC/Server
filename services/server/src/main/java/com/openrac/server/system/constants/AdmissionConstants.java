package com.openrac.server.system.constants;

import com.openrac.common.system.Environment;
import com.openrac.server.utils.SettingUtils;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Who may play here at all: the server's password, its allowed, banned and voice muted players, and
 * how often one of them may try.
 */

public class AdmissionConstants {
    public static final String SERVER_PASSWORD = Environment.getString("SERVER_PASSWORD", ""); // Empty: no password.
    public static final boolean SERVER_LOCKED = Environment.getBoolean("SERVER_LOCKED", false) || !SERVER_PASSWORD.isEmpty();

    public static final Set<String> SERVER_ALLOW_KEYS = SettingUtils.parseList(Environment.getString("SERVER_ALLOW_KEYS", "")); // Empty lets everyone in.

    // The operator's own lists of player keys and device ids.
    public static final Set<String> BANNED_KEYS = readIdentifiers("BANNED_KEYS");
    public static final Set<String> BANNED_DEVICES = readIdentifiers("BANNED_DEVICES");
    public static final Set<String> VOICE_MUTED_KEYS = readIdentifiers("VOICE_MUTED_KEYS");
    public static final Set<String> VOICE_MUTED_DEVICES = readIdentifiers("VOICE_MUTED_DEVICES");

    // A fast loop of cancellations must not pin a game's last place.
    public static final int ATTEMPT_INTERVAL_MILLIS = 750;
    public static final int MAX_ATTEMPTS = 8192; // Identities remembered at once.

    // Wrong passwords, counted for the server and every room together.
    public static final int FAILURE_WINDOW_MILLIS = 600_000;
    public static final int MAX_IDENTITY_FAILURES = 5;
    public static final int MAX_ADDRESS_FAILURES = 20;
    public static final int MAX_FAILURE_RECORDS = 32_768;

    // Deriving a password's key is slow on purpose, so few run.
    public static final int PASSWORD_WORKERS = 8;
    public static final int PASSWORD_ITERATIONS = 120_000;
    public static final int PASSWORD_KEY_BITS = 256;
    public static final int PASSWORD_SALT_BYTES = 16;

    /**
     * Reads one of the operator's lists exactly as written, spaces included.
     * @param setting The setting's name.
     * @return The identifiers it names.
     */

    private static Set<String> readIdentifiers(String setting) {
        return Arrays.stream(Environment.getString(setting, "").split(",")).filter(identifier -> !identifier.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }
}
