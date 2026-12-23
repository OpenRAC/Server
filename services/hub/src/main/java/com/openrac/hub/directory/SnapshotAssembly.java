package com.openrac.hub.directory;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.hub.system.constants.DirectoryConstants;

import java.io.ByteArrayOutputStream;
import java.util.List;

/**
 * Puts a snapshot back together from its parts on a game server.
 */

public final class SnapshotAssembly {
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private long number;
    private int length;

    /**
     * Takes the next part. The transport's entry number must match the signed manifest before any
     * record is published.
     * @param part The packet's payload.
     * @param target The empty log to fill.
     * @return Whether the snapshot is complete and restored.
     */

    public boolean accept(InputBuffer part, NameLog target) {
        long last = part.readLong();
        int total = part.readInt();
        int offset = part.readInt();

        // Parts arrive in order, each as long as it can be.
        if (offset != bytes.size() || last < 0 || total < 1 || total > DirectoryConstants.MAX_SNAPSHOT_BYTES || offset >= total
                || part.size() != Math.min(DirectoryConstants.SNAPSHOT_PART_BYTES, total - offset)) throw new IllegalArgumentException();

        // The first part says what the others must agree on.
        if (offset == 0) {
            number = last;
            length = total;
        }

        // A second snapshot cannot continue the first.
        if (last != number || total != length) throw new IllegalArgumentException();

        bytes.writeBytes(part.readRemainingBytes());

        // More parts are on their way.
        if (bytes.size() < length) return false;

        List<String> lines = new InputBuffer(bytes.toByteArray()).readUtf8(length, DirectoryConstants.MAX_SNAPSHOT_BYTES).lines().toList();

        // The signed number must be the announced one.
        if (lines.isEmpty() || !lines.getLast().startsWith(DirectoryConstants.SNAPSHOT_DOMAIN + ":" + number + ":")) throw new IllegalArgumentException();

        target.restore(lines);

        return true;
    }
}
