package com.openrac.common.net.packets.model.servers;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.system.constants.StatusConstants;

import java.nio.BufferUnderflowException;
import java.nio.charset.StandardCharsets;

/**
 * Public status shared by TLS probes and negotiated hub snapshots. No player identities.
 * @param description The server's own line about itself.
 * @param capacity How many seats its rooms have together.
 * @param modes The game modes it offers, one bit each.
 * @param flags The status flags.
 * @param admins How many administrators are online.
 */

public record ServerDetails(String description, int capacity, int modes, int flags, int admins) {
    /**
     * Rejects unbounded or unknown fields before a heartbeat publishes them.
     */

    public ServerDetails {
        boolean printable = description.getBytes(StandardCharsets.UTF_8).length <= StatusConstants.DESCRIPTION_BYTES
                && description.codePoints().noneMatch(Character::isISOControl);
        boolean counted = capacity >= 1 && capacity <= StatusConstants.MAX_PEOPLE && admins >= 0 && admins <= StatusConstants.MAX_PEOPLE;
        boolean known = modes >= 1 && modes <= StatusConstants.ALL_MODES && (flags & ~StatusConstants.KNOWN_FLAGS) == 0;

        // Only a broken or hostile server sends such a status.
        if (!printable || !counted || !known) throw new BufferUnderflowException();
    }

    /**
     * Reads the details that end a status frame.
     * @param payload The rest of the frame.
     * @return The complete details.
     */

    public static ServerDetails read(InputBuffer payload) {
        ServerDetails details = new ServerDetails(payload.readStrictString(StatusConstants.DESCRIPTION_BYTES), payload.readInt(), payload.readUnsignedByte(),
                payload.readUnsignedByte(), payload.readInt());

        // Nothing follows the details in this version.
        if (payload.size() != 0) throw new BufferUnderflowException();

        return details;
    }

    /**
     * Appends the details to a status frame.
     * @param packet The frame, whose version says that they follow.
     */

    public void write(OutputBuffer packet) {
        packet.writeString(description);
        packet.writeInt(capacity);
        packet.writeUnsignedByte(modes);
        packet.writeUnsignedByte(flags);
        packet.writeInt(admins);
    }
}
