package com.openrac.common.net.packets.out;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.values.MapRefusal;

/**
 * A server's custom maps: the offer, a room's map, the players' downloads and the files.
 */

public class MapsPacket extends OutgoingPacket {
    /**
     * Writes the packet id and a maps opcode, for the constructors below.
     * @param opcode The maps opcode.
     */

    public MapsPacket(Opcodes.Maps opcode) {
        super(Packets.MAPS.ordinal(), opcode.ordinal());
    }

    /**
     * ROOM_MAP from the server: the map a room plays.
     * @param party The party's id.
     * @param number The map's number, 0 for a map of the disc.
     */

    public MapsPacket(int party, int number) {
        this(Opcodes.Maps.ROOM_MAP);

        writeInt(party);
        writeShort((short) number);
    }

    /**
     * REFUSED: why there is no download.
     * @param reason The reason.
     */

    public MapsPacket(MapRefusal reason) {
        this(Opcodes.Maps.REFUSED);

        writeUnsignedByte(reason.ordinal());
    }

    /**
     * MEMBER: how far a member is with the room's map.
     * @param session The member's session id.
     * @param state The member's state.
     * @return The packet.
     */

    public static MapsPacket createMember(int session, int state) {
        MapsPacket packet = new MapsPacket(Opcodes.Maps.MEMBER);

        packet.writeInt(session);
        packet.writeUnsignedByte(state);

        return packet;
    }

    /**
     * DATA: a piece of a map's file.
     * @param content The whole file.
     * @param offset Where the piece starts.
     * @param length How long it is.
     * @return The packet.
     */

    public static MapsPacket createData(byte[] content, int offset, int length) {
        MapsPacket packet = new MapsPacket(Opcodes.Maps.DATA);

        packet.writeInt(offset);
        packet.write(content, offset, length);

        return packet;
    }
}
