package com.openrac.hub.system.constants;

import com.openrac.common.system.Environment;

import java.time.Duration;
import java.util.Set;

/**
 * Limits of the signed name directory. The domains open every record of their kind, so a signature
 * for one can never pass as another.
 */

public class DirectoryConstants {
    public static final String CHANGE_DOMAIN = "openrac-id-v1";
    public static final String ENTRY_DOMAIN = "openrac-log-v1";
    public static final String SNAPSHOT_DOMAIN = "openrac-snapshot-v1";
    public static final String PAIRING_DOMAIN = "openrac-pair-v1:";

    // Signed records.
    public static final int MAX_CHANGE_LENGTH = 1024;
    public static final int MAX_ENTRY_LENGTH = 1536;
    public static final int MAX_CERTIFICATE_LENGTH = 7168; // The complete login must fit the game's pipe.
    public static final String WORK_PREFIX = "000000"; // What the hash of a registration or claim starts with.
    public static final int MAX_DEVICES = 16;
    public static final String EMPTY_HASH = "0".repeat(64); // Ahead of the first entry.

    // One launcher request.
    public static final int MAX_REQUEST_LENGTH = 1100;
    public static final int MAX_PASSWORD_BYTES = 72; // As much as the password hash reads.

    public static final int GUEST_NAME_LENGTH = 10; // After "Guest ", within the game's name field.
    public static final long NAME_HOLD_SECONDS = Duration.ofDays(30).toSeconds(); // A released name waits this long for its owner.
    public static final long RECOVERY_WAIT_SECONDS = Duration.ofHours(72).toSeconds(); // Every device can veto meanwhile.
    public static final long RECOVERY_BLOCK_SECONDS = Duration.ofDays(7).toSeconds(); // No new request after a veto.

    // A new device shows a code, and an existing one approves it.
    public static final int PAIRING_CODE_LENGTH = 12;
    public static final int PAIRING_SECONDS = 300;
    public static final int PAIRING_CLOCK_SKEW_SECONDS = 60;
    public static final int MAX_PAIRINGS = 4096;

    // Wrong passwords on one old name, from everywhere together.
    public static final int MIGRATION_ATTEMPTS = 5;
    public static final int MIGRATION_WINDOW_SECONDS = 600;
    public static final int MAX_MIGRATION_NAMES = 10_000;

    // Copies of the log on the game servers.
    public static final int ENTRIES_PER_PACKET = 30; // Even the longest entries fit one frame.
    public static final int REPLICA_CACHE_MB = 4;
    public static final int SNAPSHOT_PART_BYTES = 48 * 1024;
    public static final int MAX_SNAPSHOT_BYTES = 64 << 20;
    public static final int MANIFEST_FIELDS = 6; // Of its last line.

    /**
     * @return Public keys that may take a name away.
     */

    public static Set<String> getAdministrators() {
        return Set.of(Environment.getString("NAMES_ADMINS", "").split(","));
    }

    /**
     * @return The public archive an empty hub starts from, or blank.
     */

    public static String getImportFolder() {
        return Environment.getString("NAMES_IMPORT", "");
    }

    /**
     * @return Where the hub writes its public archive.
     */

    public static String getExportFolder() {
        return Environment.getString("NAMES_EXPORT", "data/names");
    }
}
