package com.openrac.server.game.session;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.logger.Log;
import com.openrac.hub.controllers.DirectoryController;
import com.openrac.hub.directory.Directory;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.system.constants.DirectoryConstants;
import com.openrac.server.system.constants.NameConstants;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Supplier;

/**
 * This server's own copy of the hub's signed name log, which logins are checked against. A hub in
 * the same process shares its log instead. The class monitor guards opening it.
 */

public final class NameReplica {
    private static NameLog replica; // Null until the first login or page needs it.

    /**
     * Stops an official server before it registers, when its local directory cannot be trusted.
     */

    public static void requireOfficial() {
        Directory local = DirectoryController.getDirectory();

        requireOfficial(NameConstants.NAMES_HUB_KEY, local == null ? null : local.getKey().publicKey(), NameReplica::getLog);
    }

    /**
     * Checks the trusted key, then that the log behind it opens and reads.
     * @param pin The hub key this server trusts.
     * @param hub The key of the hub in this process, or null.
     * @param open Opens the log.
     */

    static void requireOfficial(String pin, String hub, Supplier<NameLog> open) {
        checkPin(pin, hub);

        try {
            open.get().getSize();
        } catch (RuntimeException failure) {
            String reason = "Set NAMES_HUB_KEY to the hub public key and NAMES_INDEX to a readable, writable replica. Check NAMES_SNAPSHOT if set.";

            Log.error(reason);
            throw new IllegalStateException(reason, failure);
        }
    }

    /**
     * Checks the key of a hub in this process, before its listeners open.
     * @param hub The hub's public key.
     */

    public static void requireOfficialKey(String hub) {
        checkPin(NameConstants.NAMES_HUB_KEY, hub);
    }

    /**
     * Stops the server unless it trusts one valid key, the local hub's when there is one.
     * @param pin The hub key this server trusts.
     * @param hub The key of the hub in this process, or null.
     */

    private static void checkPin(String pin, String hub) {
        // A hub elsewhere shows its key later, in its signatures.
        if (PlayerKeys.isValid(pin) && (hub == null || pin.equals(hub))) return;

        String reason = "Set NAMES_HUB_KEY to the hub public key and NAMES_INDEX to the local name replica.";

        Log.error(reason);
        throw new IllegalStateException(reason);
    }

    /**
     * Opens the replica's file, starting an empty one from the operator's snapshot when set.
     * @return The verified log.
     */

    private static NameLog open() {
        String pin = NameConstants.NAMES_HUB_KEY;

        // Unlisted private servers can check initial device certificates locally.
        Path path = PlayerKeys.isValid(pin) ? Path.of(NameConstants.NAMES_INDEX) : null;
        NameLog opened = new NameLog(pin, DirectoryConstants.getAdministrators(), path);

        try {
            // The optional checkpoint must be signed by the pinned hub.
            if (opened.getSize() == 0 && !NameConstants.NAMES_SNAPSHOT.isEmpty()) opened.restore(Files.readAllLines(Path.of(NameConstants.NAMES_SNAPSHOT)));
        } catch (IOException | RuntimeException exception) {
            opened.close();
            throw new IllegalStateException("Invalid name snapshot.", exception);
        }

        return opened;
    }

    /**
     * @return The local log, or the hub's own in single-process mode.
     */

    public static synchronized NameLog getLog() {
        Directory local = DirectoryController.getDirectory();

        // Single-process mode sees every committed change immediately.
        if (local != null) return local.getLog();

        // Offline logins keep using the last verified index.
        if (replica == null) replica = open();

        return replica;
    }
}
