package com.openrac.server.database.moderation;

import com.openrac.common.moderation.BanList;
import com.openrac.server.game.moderation.BanListSource;
import com.openrac.server.system.constants.ModerationConstants;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * The last verified release of each ban list on disk, so a restart keeps the bans while a list's
 * server is down.
 */

public final class BanListCache {
    private final Path folder = Path.of(ModerationConstants.MODERATION_DIR, "lists");

    /**
     * Reads the release a list had last.
     * @param source The list.
     * @return The release, or null when there is none yet.
     */

    public BanList load(BanListSource source) {
        Path file = getFile(source);

        try {
            return Files.exists(file) ? BanList.verify(Files.readString(file), source.issuer(), source.key()) : null;
        } catch (IOException | IllegalArgumentException exception) {
            throw new IllegalStateException("Cannot verify cached ban list " + source.issuer(), exception);
        }
    }

    /**
     * Replaces a list's release.
     * @param source The list.
     * @param release The signed release.
     * @throws IOException If the folder cannot be written.
     */

    public void save(BanListSource source, String release) throws IOException {
        Files.createDirectories(folder);

        Path draft = Files.createTempFile(folder, "list", ".tmp");

        Files.writeString(draft, release);
        Files.move(draft, getFile(source), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * @param source A list.
     * @return Where its release is kept. A new key never reads the old key's file.
     */

    private Path getFile(BanListSource source) {
        return folder.resolve(source.issuer() + "-" + source.key() + ".json");
    }
}
