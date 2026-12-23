package com.openrac.hub.directory;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.system.constants.DirectoryConstants;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * The signed last line of a snapshot: which entry it stands for, and the hash of every row above it.
 * @param number The last entry it includes.
 * @param hash That entry's hash.
 * @param time When the hub made it.
 * @param rows The hash of the rows.
 */

record SnapshotManifest(long number, String hash, long time, String rows) {

    /**
     * Reads and verifies a manifest.
     * @param line The snapshot's last line.
     * @param hub The hub that must have signed it.
     * @return The manifest.
     */

    static SnapshotManifest read(String line, String hub) {
        String[] fields = line.split(":");
        int signature = DirectoryConstants.MANIFEST_FIELDS - 1;

        Refusal.SNAPSHOT.unless(fields.length == DirectoryConstants.MANIFEST_FIELDS && fields[0].equals(DirectoryConstants.SNAPSHOT_DOMAIN)
                && PlayerKeys.isValid(fields[2]) && PlayerKeys.verify(hub, String.join(":", Arrays.copyOf(fields, signature)), fields[signature]));

        return new SnapshotManifest(Long.parseLong(fields[1]), fields[2], Long.parseLong(fields[3]), fields[4]);
    }

    /**
     * @param key The hub's key.
     * @return The signed line.
     */

    String sign(ServerKey key) {
        String body = DirectoryConstants.SNAPSHOT_DOMAIN + ":" + number + ":" + hash + ":" + time + ":" + rows;

        return body + ":" + key.sign(body.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * @param identities How many identities the snapshot holds.
     * @param empty Whether it has no rows at all.
     * @return Whether the numbers fit each other.
     */

    boolean isPlausible(int identities, boolean empty) {
        boolean unused = hash.equals(DirectoryConstants.EMPTY_HASH);

        // Only an untouched log has neither identities nor entries.
        return number >= identities && number < Long.MAX_VALUE && time >= 0 && (number == 0 ? empty && unused : identities > 0 && !unused);
    }
}
