package com.openrac.net.packets.model;

import java.nio.BufferUnderflowException;
import java.nio.charset.StandardCharsets;

/** Public status shared by TLS probes and negotiated hub snapshots. No player identities. */
public record ServerDetails(String description, int capacity, int modes, int flags, int admins) {
    public static final int CAPABILITY = 4096;
    public static final int VERSION = 2;
    public static final int VOICE = 1;
    public static final int RANKED = 2;
    public static final int LOCKED = 4;

    /** Reject truncated or unbounded display fields before publishing a heartbeat. */
    public ServerDetails {
        if (description.getBytes(StandardCharsets.UTF_8).length > 192 || description.codePoints().anyMatch(Character::isISOControl)
                || capacity < 1 || capacity > 65535 || modes < 1 || modes > 7 || (flags & ~7) != 0 || admins < 0 || admins > 65535)
            throw new BufferUnderflowException();
    }

    /** @param out Status or count frame with the version selected by its enclosing protocol. */
    public void write(OutputBuffer out) {
        out.writeString(description);
        out.writeInt(capacity);
        out.writeUnsignedByte(modes);
        out.writeUnsignedByte(flags);
        out.writeInt(admins);
    }

    /** @return One complete status suffix from a registered server. */
    public static ServerDetails read(InputBuffer in) {
        ServerDetails details = new ServerDetails(in.readStrictString(192), in.readInt(), in.readUnsignedByte(), in.readUnsignedByte(), in.readInt());
        if (in.size() != 0) throw new BufferUnderflowException();
        return details;
    }
}
