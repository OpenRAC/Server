package com.openrac.server.database.moderation;

import com.google.gson.Gson;

import com.openrac.common.utils.logger.Log;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Keeps this server's moderation in two files: the policy as one JSON snapshot, and an append-only
 * log of every decision. Readers get the last published snapshot without a lock.
 */

public final class ModerationStore {
    private static final String POLICY_FILE = "policy.json";
    private static final String TEMPORARY_FILE = "policy.tmp";
    private static final String AUDIT_FILE = "actions.jsonl";

    private static final Gson json = new Gson();

    private final Path directory;

    private volatile ModerationState state;

    /**
     * Opens the store and reads the saved policy.
     * @param directory The folder both files are in.
     */

    public ModerationStore(Path directory) {
        this.directory = directory;

        Path policy = directory.resolve(POLICY_FILE);

        try {
            // The first start has nothing to read.
            state = Files.exists(policy) ? Objects.requireNonNull(json.fromJson(Files.readString(policy), ModerationState.class)) : new ModerationState();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /**
     * Changes the policy and logs who did it. Only publish the new snapshot after its replacement and
     * audit have reached disk.
     * @param audit The decision behind the change, or null for bookkeeping.
     * @param change What to change on the new snapshot.
     * @return Whether both reached the disk.
     */

    public synchronized boolean commit(AuditEntry audit, Consumer<ModerationState> change) {
        try {
            ModerationState copy = state.copy();

            copy.prune(System.currentTimeMillis());
            change.accept(copy);

            Files.createDirectories(directory);
            Files.writeString(directory.resolve(TEMPORARY_FILE), json.toJson(copy));

            // Bookkeeping has no operator to name.
            if (audit != null) append(audit);

            Files.move(directory.resolve(TEMPORARY_FILE), directory.resolve(POLICY_FILE), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            state = copy;

            return true;
        } catch (IOException exception) {
            Log.warning("Could not commit moderation policy.");
            return false;
        }
    }

    /**
     * Logs a decision that changes no policy.
     * @param audit The decision.
     * @return Whether it reached the disk.
     */

    public synchronized boolean log(AuditEntry audit) {
        try {
            Files.createDirectories(directory);
            append(audit);

            return true;
        } catch (IOException exception) {
            Log.warning("Could not commit moderation policy.");
            return false;
        }
    }

    /**
     * Adds a line to the audit log.
     * @param audit The decision.
     * @throws IOException If it cannot be written.
     */

    private void append(AuditEntry audit) throws IOException {
        Files.writeString(directory.resolve(AUDIT_FILE), json.toJson(audit) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    /**
     * @return The last published snapshot, which must not be changed.
     */

    public ModerationState getState() {
        return state;
    }
}
