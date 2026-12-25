package com.openrac.server;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.out.PartyPacket;

/**
 * The party requests clients of each age send, for the tests that play one.
 */

public final class PartyRequests {
    /**
     * @param description The party's description.
     * @param family The host's game family.
     * @param values The host's players and the slots it asks for, from clients that send them.
     * @return A CREATE that names its family.
     */

    public static PartyPacket create(String description, String family, int... values) {
        return append(new PartyPacket(Opcodes.Party.CREATE, description), family, values);
    }

    /**
     * @param code The join code.
     * @param family The joiner's game family.
     * @param values The joiner's players, from clients that send them.
     * @return A JOIN that names its family.
     */

    public static PartyPacket join(String code, String family, int... values) {
        return append(new PartyPacket(Opcodes.Party.JOIN, code), family, values);
    }

    /**
     * @param family The finder's game family.
     * @return A FIND that names its family.
     */

    public static PartyPacket find(String family) {
        return append(new PartyPacket(Opcodes.Party.FIND), family);
    }

    /**
     * @param family The asker's game family.
     * @param flags What the listings should carry besides.
     * @return A LIST that names its family.
     */

    public static PartyPacket list(String family, int flags) {
        return append(new PartyPacket(Opcodes.Party.LIST), family, flags);
    }

    /**
     * @param bytes The bytes to list the party with.
     * @return An ADVERT.
     */

    public static PartyPacket advert(byte[] bytes) {
        PartyPacket packet = new PartyPacket(Opcodes.Party.ADVERT);

        packet.writeBytes(bytes);

        return packet;
    }

    /**
     * @param state Where the host's match stands.
     * @param flags The state's flags.
     * @return A STATE.
     */

    public static PartyPacket state(MatchState state, int flags) {
        PartyPacket packet = new PartyPacket(Opcodes.Party.STATE);

        packet.writeUnsignedByte(state.ordinal());
        packet.writeUnsignedByte(flags);

        return packet;
    }

    /**
     * @param seconds How long the client may be silent.
     * @return A LOADING.
     */

    public static PartyPacket loading(int seconds) {
        PartyPacket packet = new PartyPacket(Opcodes.Party.LOADING);

        packet.writeShort((short) seconds);

        return packet;
    }

    /**
     * @param code The party's join code, empty in the lobby.
     * @param id The session to take back.
     * @param token Its resume token.
     * @return A RESUME.
     */

    public static PartyPacket resume(String code, int id, long token) {
        PartyPacket packet = new PartyPacket(Opcodes.Party.RESUME, code);

        packet.writeInt(id);
        packet.writeLong(token);

        return packet;
    }

    /**
     * @param code The join code of the party the connection dropped out of.
     * @param id The id of the session to take back.
     * @param token That session's resume token.
     * @param received How many RELAY packets the client got.
     * @return A RESUME of a client that counts them.
     */

    public static PartyPacket resume(String code, int id, long token, int received) {
        PartyPacket packet = resume(code, id, token);

        packet.writeInt(received);

        return packet;
    }

    /**
     * @param declines Whether a new host says it cannot host.
     * @param ids Otherwise the sessions the host names to follow it, first choice first.
     * @return A HOST_CHANGED.
     */

    public static PartyPacket successors(boolean declines, int... ids) {
        PartyPacket packet = new PartyPacket(Opcodes.Party.HOST_CHANGED);

        packet.writeUnsignedByte(declines ? 1 : 0);
        packet.writeUnsignedByte(ids.length);

        for (int id : ids) packet.writeInt(id);

        return packet;
    }

    /**
     * Ends a request with the fields newer clients add.
     * @param packet The request.
     * @param family The sender's game family.
     * @param values The bytes that follow it.
     * @return The request.
     */

    private static PartyPacket append(PartyPacket packet, String family, int... values) {
        packet.writeString(family);

        for (int value : values) packet.writeUnsignedByte(value);

        return packet;
    }
}
