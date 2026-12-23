package com.openrac.server.database;

import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.modset.InvalidModSetException;
import com.openrac.server.game.modset.ModSetValidator;
import com.openrac.server.system.constants.ModSetConstants;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The file the mod sets survive a restart in: a magic number, a version and a count, then each set's
 * code, last read, length and bytes.
 */

final class ModSetFile {
    private ModSetFile() {}

    /**
     * Writes every set to a file, replacing it in one step.
     * @param file The file.
     * @param sets The sets by code, in the order they come back in.
     * @throws IOException If it cannot be written.
     */

    static void write(Path file, Map<String, StoredModSet> sets) throws IOException {
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");

        // A file name alone has no parent to create.
        if (file.getParent() != null) Files.createDirectories(file.getParent());

        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temporary)))) {
            out.writeInt(ModSetConstants.FILE_MAGIC);
            out.writeInt(ModSetConstants.FILE_VERSION);
            out.writeInt(sets.size());

            for (Map.Entry<String, StoredModSet> entry : sets.entrySet()) {
                StoredModSet set = entry.getValue();

                out.writeUTF(entry.getKey());
                out.writeLong(set.getReadAt());
                out.writeInt(set.getBody().length);
                out.write(set.getBody());
            }
        }

        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /**
     * Reads back what {@link #write} wrote. A set that no longer passes the checks is skipped.
     * @param file The file.
     * @return The sets by code, in the order they were written.
     * @throws IOException If it cannot be read, or is no mod set file.
     */

    static Map<String, StoredModSet> read(Path file) throws IOException {
        Map<String, StoredModSet> sets = new LinkedHashMap<>();

        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            // Anything else was not written by this store.
            if (in.readInt() != ModSetConstants.FILE_MAGIC || in.readInt() != ModSetConstants.FILE_VERSION) throw new IOException("not a mod set store");

            int count = in.readInt();

            for (int i = 0; i < count; i++) {
                String code = in.readUTF();
                long readAt = in.readLong();
                int length = in.readInt();

                // A damaged length must not allocate gigabytes.
                if (length < 0 || length > ModSetConstants.MODSET_MAX_BODY_BYTES) throw new IOException("damaged mod set store");

                byte[] body = in.readNBytes(length);

                try {
                    sets.put(code, new StoredModSet(body, ModSetValidator.check(body), readAt));
                } catch (InvalidModSetException exception) {
                    Log.warning("Skipped stored mod set " + code + ": " + exception.getMessage() + ".");
                }
            }
        }

        return sets;
    }
}
