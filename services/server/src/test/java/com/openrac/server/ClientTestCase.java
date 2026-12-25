package com.openrac.server;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.out.HelloPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.Clock;
import com.openrac.server.controllers.SweepController;
import com.openrac.server.system.constants.PartyConstants;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Plays whole games over the wire: every client a test connects has the server's own pipeline, and
 * is closed after the test.
 */

public abstract class ClientTestCase {
    protected static final String FAMILY = "rac3-60-1"; // The family modern clients play.
    protected static final String RAC1 = PartyConstants.DEFAULT_FAMILY;
    protected static final String RAC2 = "rac2-ntsc-1";
    protected static final int PROTOCOL = 2; // The relay protocol modern clients speak.
    protected static final int WIDTH = 24; // The players they show.

    protected final List<Client> clients = new ArrayList<>();

    /**
     * Closes every client's connection, and gives up the slots that would wait for some of them.
     */

    @AfterEach
    void closeClients() {
        for (Client client : clients) client.channel.close();

        SweepController.sweep(Clock.now() + TimeUnit.HOURS.toMillis(1));
    }

    /**
     * @return A new connection that said nothing yet.
     */

    protected Client open() {
        Client client = new Client();

        clients.add(client);

        return client;
    }

    /**
     * Connects a client of the oldest kind.
     * @param name Its display name.
     * @return The client, its greeting read.
     */

    protected Client connect(String name) {
        Client client = open();

        client.hello(name);

        return client;
    }

    /**
     * Connects a client that says what it can do.
     * @param name Its display name.
     * @param features Its feature bits.
     * @return The client, its greeting read.
     */

    protected Client connect(String name, int features) {
        Client client = open();

        client.send(new HelloPacket("0.1.0", name, features));
        client.readGreeting();

        return client;
    }

    /**
     * Connects a client that comes back with RESUME after a drop.
     * @param name Its display name.
     * @return The client, its greeting read.
     */

    protected Client connectResuming(String name) {
        return connect(name, CapabilityConstants.CLIENT_RESUMES);
    }

    /**
     * Connects a client that reads slots, keeps its connection alive and names its game.
     * @param name Its display name.
     * @return The client, its greeting read.
     */

    protected Client connectModern(String name) {
        return connectModern(name, CapabilityConstants.CLIENT_SLOTS | CapabilityConstants.CLIENT_KEEPS_ALIVE, PROTOCOL, WIDTH);
    }

    /**
     * Connects a client that names its game.
     * @param name Its display name.
     * @param features Its feature bits.
     * @param protocol The relay protocol it speaks.
     * @param width The players it shows.
     * @return The client, its greeting read.
     */

    protected Client connectModern(String name, int features, int protocol, int width) {
        Client client = open();

        client.send(new HelloPacket("0.1.0", name, features, protocol, "test-build", DiscRegion.PAL, width));
        client.readGreeting();

        return client;
    }

    /**
     * Puts clients of the oldest kind into one party, leaving no notice unread.
     * @param host The client that opens the party.
     * @param members The clients that join it, in order.
     * @return The party's join code.
     */

    protected static String gather(Client host, Client... members) {
        String code = host.create();

        for (int i = 0; i < members.length; i++) {
            members[i].join(code, i + 2);

            // Everyone already in hears of each new member.
            host.receiveParty(Opcodes.Party.JOINED);

            for (int j = 0; j < i; j++) members[j].receiveParty(Opcodes.Party.JOINED);
        }

        return code;
    }

    /**
     * @return A host and its only member, both of the oldest kind.
     */

    protected Client[] connectPair() {
        Client host = connect("Ratchet");
        Client member = connect("Clank");

        gather(host, member);

        return new Client[] {host, member};
    }

    /**
     * Opens a party as a modern client.
     * @param host The client.
     * @param values Its players and the slots it asks for, when it names them.
     * @return The party's join code.
     */

    protected static String createRoom(Client host, int... values) {
        host.send(PartyRequests.create("Room", FAMILY, values));

        String code = host.receiveParty(Opcodes.Party.INFO).readString();

        host.receiveParty(Opcodes.Party.SLOTS);

        return code;
    }

    /**
     * Opens a party as a client that names its family.
     * @param host The client.
     * @param description The party's description.
     * @param family The client's game family.
     * @return The party's join code.
     */

    protected static String createRoom(Client host, String description, String family) {
        host.send(PartyRequests.create(description, family));

        return host.receiveParty(Opcodes.Party.INFO).readString();
    }

    /**
     * Joins a party as a modern client.
     * @param joiner The client.
     * @param code The join code.
     * @param values Its players, when it names them.
     */

    protected static void joinRoom(Client joiner, String code, int... values) {
        joiner.send(PartyRequests.join(code, FAMILY, values));
        joiner.receiveParty(Opcodes.Party.INFO);
        joiner.receiveParty(Opcodes.Party.SLOTS);
    }

    /**
     * Opens a party of three modern clients, leaving no notice unread.
     * @return The host, then the members in slot order.
     */

    protected Client[] connectTrio() {
        Client host = connectModern("Ratchet");
        String code = createRoom(host);
        Client first = connectModern("Clank");
        Client second = connectModern("Qwark");

        joinRoom(first, code);
        readJoined(host);
        joinRoom(second, code);
        readJoined(host);
        readJoined(first);

        return new Client[] {host, first, second};
    }

    /**
     * Reads the notice of a newcomer, and the slots that follow it.
     * @param member A modern client that was in the party before.
     * @return The newcomer's session id and slot.
     */

    protected static int[] readJoined(Client member) {
        InputBuffer joined = member.receiveParty(Opcodes.Party.JOINED);
        int id = joined.readInt();

        joined.readString();

        int slot = joined.readUnsignedByte();

        member.receiveParty(Opcodes.Party.SLOTS);

        return new int[] {id, slot};
    }

    /**
     * @param client A client that reads slots.
     * @return Each member's slot by its session id, as the next packet lists them.
     */

    protected static Map<Integer, Integer> readSlots(Client client) {
        InputBuffer payload = client.receiveParty(Opcodes.Party.SLOTS);
        Map<Integer, Integer> slots = new HashMap<>();
        int count = payload.readUnsignedByte();

        for (int i = 0; i < count; i++) slots.put(payload.readInt(), payload.readUnsignedByte());

        return slots;
    }

    /**
     * @param client A client that was refused.
     * @param reason The reason expected.
     * @return The text that comes with it.
     */

    protected static String readError(Client client, Opcodes.Error reason) {
        InputBuffer error = client.receive(Packets.ERROR);

        Assertions.assertEquals(reason, Opcodes.Error.get(error.readUnsignedByte()));

        return error.readString();
    }

    /**
     * Checks who hosts now.
     * @param client A member.
     * @param id The new host expected.
     * @return The rest of the notice.
     */

    protected static InputBuffer assertHost(Client client, int id) {
        InputBuffer change = client.receiveParty(Opcodes.Party.HOST_CHANGED);

        Assertions.assertEquals(id, change.readInt());

        return change;
    }

    /**
     * Checks the notice of a member that dropped or came back.
     * @param client Another member.
     * @param id The member's session id.
     * @param back Whether it came back.
     */

    protected static void assertNotice(Client client, int id, boolean back) {
        InputBuffer notice = client.receiveParty(Opcodes.Party.RESUME);

        Assertions.assertEquals(id, notice.readInt());
        Assertions.assertEquals(back ? 1 : 0, notice.readUnsignedByte());
    }
}
