package com.openrac.server;

import org.junit.jupiter.api.Assertions;

import com.openrac.common.net.EmbeddedPeer;
import com.openrac.common.net.netty.PacketChannelInitializer;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.HelloPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.netty.GameChannelInitializer;
import com.openrac.server.system.constants.ConnectionConstants;
import com.openrac.server.system.constants.SessionConstants;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One TCP connection to the server's pipeline, or another one, run on an embedded channel.
 */

public class Client extends EmbeddedPeer {
    public int id;
    public long token; // The UDP token the server sent after hello.
    public int features; // The bits of what the server said it takes.
    public long resumeToken; // The token that takes this session back.

    /**
     * Builds the server's pipeline on the embedded channel.
     */

    public Client() {
        this(new GameChannelInitializer());
    }

    /**
     * Builds another pipeline on the embedded channel, such as the hub's or a hub link's.
     * @param initializer The pipeline to build.
     */

    public Client(PacketChannelInitializer initializer) {
        super(initializer);
    }

    /**
     * Says hello, then reads the session id and the UDP offer.
     * @param name The display name.
     */

    public void hello(String name) {
        send(new HelloPacket("0.1.0", name));
        readGreeting();
    }

    /**
     * Reads the session id and the UDP offer.
     * @return Optional offer fields after the resume token.
     */

    public InputBuffer readGreeting() {
        InputBuffer hello = receive(Packets.HELLO);
        id = hello.readInt();

        Session session = SessionController.get(id);

        // Newer clients also learn which protocols the server takes.
        if (session != null && session.getChannel() == channel && session.hasAdminProtocol()) {
            Assertions.assertEquals(1, hello.readUnsignedByte());
            Assertions.assertEquals(SessionConstants.MIN_CLIENT_PROTOCOL, hello.readUnsignedShort());
            Assertions.assertEquals(SessionConstants.MAX_CLIENT_PROTOCOL, hello.readUnsignedShort());
        }

        Assertions.assertEquals(0, hello.size());

        InputBuffer udp = receive(Packets.UDP);

        token = udp.readLong();
        Assertions.assertEquals(ConnectionConstants.PORT, udp.readInt());
        features = udp.readUnsignedByte();
        resumeToken = udp.readLong();

        return udp;
    }

    /**
     * Creates a party.
     * @return The party's join code.
     */

    public String create() {
        send(new PartyPacket(Opcodes.Party.CREATE));

        InputBuffer info = receiveParty(Opcodes.Party.INFO);
        String code = info.readString();

        Assertions.assertEquals(id, info.readInt());
        Assertions.assertEquals(1, info.readUnsignedByte());

        return code;
    }

    /**
     * Joins a party, and checks the member count it is told.
     * @param code The join code.
     * @param members How many members the party has once it joined.
     */

    public void join(String code, int members) {
        send(new PartyPacket(Opcodes.Party.JOIN, code));

        InputBuffer info = receiveParty(Opcodes.Party.INFO);

        Assertions.assertEquals(code.toUpperCase(Locale.ROOT), info.readString());
        info.readInt();
        Assertions.assertEquals(members, info.readUnsignedByte());
    }

    /**
     * Reads the next packet, expecting a party notice with the opcode.
     * @param expected The party opcode expected next.
     * @return The payload after the opcode.
     */

    public InputBuffer receiveParty(Opcodes.Party expected) {
        InputBuffer payload = receive(Packets.PARTY);

        Assertions.assertEquals(expected, Opcodes.Party.get(payload.readUnsignedByte()));

        return payload;
    }

    /**
     * Reads every relayed frame the server has sent so far, in order.
     * @return Each frame's payload, after the sender's id.
     */

    public List<byte[]> receiveRelays() {
        List<byte[]> payloads = new ArrayList<>();

        // The queue may be empty, as a frame can be dropped.
        while (!channel.outboundMessages().isEmpty()) {
            InputBuffer relay = receive(Packets.RELAY);

            relay.readInt();
            payloads.add(relay.readRemainingBytes());
        }

        return payloads;
    }
}
