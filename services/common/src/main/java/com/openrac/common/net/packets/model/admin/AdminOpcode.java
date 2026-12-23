package com.openrac.common.net.packets.model.admin;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.utils.EnumUtils;

import java.nio.BufferUnderflowException;

/**
 * Opcodes of the ADMIN packet: the private link between the API, the hub and its game servers. The
 * ordinal is the wire byte, so values are only ever appended.
 */

public enum AdminOpcode {
    BEGIN, // API asks for a challenge.
    CHALLENGE, // Hub sends random bytes to sign.
    PROOF, // API sends its key and signature.
    READY, // Hub accepts the API and lists what it takes.
    SNAPSHOT, // API asks for the network since an event.
    COMMAND, // API asks the hub to act on a server.
    RESPONSE, // Hub answers the API's request.
    REPORT, // Server heartbeat with sessions, rooms and events.
    APPLY, // Hub forwards a command to a server.
    ACK, // Server says how a command went.
    DIRECTORY, // API asks a memory hub for its players.
    GAME, // Server submits a moderation action from a game.
    SOCIAL, // API reads or edits clans, recoveries and mirrors.
    MENUS, // Server publishes its menus, or the API asks for them.
    WEB, // API acts for a player signed in on the website.
    REMOVE_NAME; // API asks the hub to take a name away.

    /**
     * Reads the opcode that opens an ADMIN payload.
     * @param payload The payload after the packet id.
     * @return The opcode it names.
     */

    public static AdminOpcode read(InputBuffer payload) {
        AdminOpcode opcode = EnumUtils.get(values(), payload.readUnsignedByte());

        // A newer opcode needs a negotiated capability, so this frame is malformed.
        if (opcode == null) throw new BufferUnderflowException();

        return opcode;
    }
}
