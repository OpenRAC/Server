package com.openrac.api;

import org.junit.jupiter.api.Assertions;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.out.AccountPacket;
import com.openrac.common.net.packets.out.HelloPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.RoomConstants;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;

/**
 * One player's game, connected to the game server.
 */

final class GameClient implements AutoCloseable {
    private static final String FAMILY = "rac3-60-1";
    private static final int CAPABILITIES = CapabilityConstants.CLIENT_CHAT | CapabilityConstants.CLIENT_EXTENDED;
    private static final int TRUSTED_LISTING = RoomConstants.LIST_HIDDEN | RoomConstants.LIST_TRUSTED;
    private static final int PATIENCE = 20; // Policy updates put rosters between a request and its answer.
    private final Socket socket;
    private final DataInputStream input;
    private final DataOutputStream output;

    /**
     * @param socket A connection to the game server.
     * @throws IOException If the connection breaks.
     */

    GameClient(Socket socket) throws IOException {
        this.socket = socket;
        input = new DataInputStream(socket.getInputStream());
        output = new DataOutputStream(socket.getOutputStream());
    }

    /**
     * Quits the game.
     * @throws IOException If the connection breaks.
     */

    @Override
    public void close() throws IOException {
        socket.close();
    }

    /**
     * @param packet The packet to frame and send.
     * @throws IOException If the connection breaks.
     */

    void send(OutgoingPacket packet) throws IOException {
        output.writeInt(packet.size());
        output.write(packet.toByteArray());
        output.flush();
    }

    /**
     * @return The next packet.
     * @throws IOException If the connection breaks.
     */

    private InputBuffer receive() throws IOException {
        return new InputBuffer(input.readNBytes(input.readInt()));
    }

    /**
     * @param expected What the next packet must be.
     * @return The rest of it.
     * @throws IOException If the connection breaks.
     */

    InputBuffer receive(Packets expected) throws IOException {
        InputBuffer packet = receive();
        Assertions.assertEquals(expected.ordinal(), packet.readUnsignedByte());
        return packet;
    }

    /**
     * Reads past rosters, which a policy update may send at any time.
     * @param expected The room message to wait for.
     * @return The rest of it.
     * @throws IOException If the connection breaks.
     */

    InputBuffer receiveParty(Opcodes.Party expected) throws IOException {
        for (int i = 0; i < PATIENCE; i++) {
            InputBuffer packet = receive();
            int id = packet.readUnsignedByte();
            if (id == Packets.ROSTER.ordinal()) continue;

            Assertions.assertEquals(Packets.PARTY.ordinal(), id);
            Opcodes.Party opcode = Opcodes.Party.get(packet.readUnsignedByte());
            if (opcode == expected) return packet;

            Assertions.assertEquals(Opcodes.Party.ROLES, opcode);
        }

        throw new AssertionError("Missing party packet " + expected);
    }

    /**
     * @return Whether the server hung up.
     * @throws IOException If the connection breaks.
     */

    boolean isClosed() throws IOException {
        return input.read() == -1;
    }

    /**
     * Greets the server as a guest, and passes over its offer to use UDP.
     * @throws IOException If the connection breaks.
     */

    void greet() throws IOException {
        send(new HelloPacket("1", "Player"));
        receive(Packets.HELLO);
        receive(Packets.UDP);
    }

    /**
     * Greets the server and signs in.
     * @param token A game session.
     * @throws IOException If the connection breaks.
     */

    void signIn(String token) throws IOException {
        greet();
        authenticate(token);
    }

    /**
     * Greets the server as a current game does, signs in and shares the machine's card.
     * @param token A game session.
     * @param visible Whether others may see the card.
     * @param extensions What else this game understands.
     * @return The player's session on the server.
     * @throws IOException If the connection breaks.
     */

    int enterLobby(String token, boolean visible, int extensions) throws IOException {
        HelloPacket hello = new HelloPacket("1", "Player", CAPABILITIES, 1, "build", DiscRegion.PAL, 8);
        hello.writeString("none");
        hello.writeInt(CapabilityConstants.EXT_FILTERS | extensions);
        send(hello);
        int session = receive(Packets.HELLO).readInt();
        receive(Packets.UDP);
        authenticate(token);

        OutgoingPacket card = new OutgoingPacket(Packets.CARD.ordinal());
        card.writeUnsignedByte(1);
        card.writeString("");
        card.writeUnsignedByte(0);
        card.writeString("1");
        card.writeString("build");
        card.writeUnsignedByte(0);
        card.writeString("none");
        card.writeUnsignedByte(visible ? 1 : 0);
        send(card);
        receive(Packets.ROSTER);
        return session;
    }

    /**
     * @param token A game session the server must accept.
     * @throws IOException If the connection breaks.
     */

    private void authenticate(String token) throws IOException {
        send(new AccountPacket(Opcodes.Account.TOKEN, token));
        Assertions.assertEquals(Opcodes.Account.LOGGED_IN.ordinal(), receive(Packets.ACCOUNT).readUnsignedByte());
    }

    /**
     * Waits until this player holds a role.
     * @param self This player's session.
     * @param target Another player's session.
     * @param role The role's badge.
     * @return What the role lets this player do to the other one, one bit each.
     * @throws IOException If the connection breaks.
     */

    int awaitRole(int self, int target, int role) throws IOException {
        // A previous report can still have an outstanding roster.
        for (int i = 0; i < PATIENCE; i++) {
            InputBuffer roster = receiveParty(Opcodes.Party.ROLES);
            int count = roster.readUnsignedByte();
            int powers = -1;
            int badge = -1;

            for (int row = 0; row < count; row++) {
                int session = roster.readInt();
                int granted = roster.readUnsignedShort();
                roster.readString();
                int rank = roster.readUnsignedByte();
                if (session == self) badge = rank;
                if (session == target) powers = granted;
            }

            roster.readString();
            roster.readUnsignedByte();
            Assertions.assertEquals(0, roster.size());
            if (badge == role) return powers;
        }

        throw new AssertionError("Missing live role " + role);
    }

    /**
     * Opens a hidden room for trusted players.
     * @return Its code.
     * @throws IOException If the connection breaks.
     */

    String createTrustedRoom() throws IOException {
        PartyPacket create = createAdmission(Opcodes.Party.CREATE2);
        create.writeUnsignedByte(4);
        create.writeString("Friends");
        create.writeUnsignedByte(TRUSTED_LISTING);
        create.writeUnsignedByte(RoomConstants.PLATFORM_MASK);
        create.writeUnsignedByte(RoomConstants.INPUT_MASK);
        create.writeUnsignedByte(0);
        create.writeUnsignedByte(0);
        create.writeString("");
        send(create);
        return receiveParty(Opcodes.Party.INFO).readString();
    }

    /**
     * Joins a room by its invitation, and confirms the seat the server holds.
     * @param code The room's code.
     * @return The code of the room this player is in now.
     * @throws IOException If the connection breaks.
     */

    String joinByInvitation(String code) throws IOException {
        PartyPacket join = createAdmission(Opcodes.Party.JOIN2);
        join.writeUnsignedByte(RoomConstants.JOIN_INVITE);
        join.writeString(code);
        join.writeInt(0);
        join.writeString("");
        send(join);

        PartyPacket confirmation = new PartyPacket(Opcodes.Party.RESERVED);
        confirmation.writeUnsignedByte(RoomConstants.POLICY_VERSION);
        confirmation.writeLong(receiveParty(Opcodes.Party.RESERVED).readLong());
        send(confirmation);
        return receiveParty(Opcodes.Party.INFO).readString();
    }

    /**
     * @param opcode How to enter a room.
     * @return The start of that request, for one player.
     */

    private static PartyPacket createAdmission(Opcodes.Party opcode) {
        PartyPacket packet = new PartyPacket(opcode);
        packet.writeUnsignedByte(RoomConstants.POLICY_VERSION);
        packet.writeString(FAMILY);
        packet.writeUnsignedByte(1);
        return packet;
    }
}
