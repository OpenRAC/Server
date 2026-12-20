package com.openrac.server;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.MatchState;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.out.HelloPacket;
import com.openrac.net.packets.out.PartyPacket;
import com.openrac.net.packets.out.RelayPacket;
import com.openrac.server.party.PartyController;
import com.openrac.utils.Clock;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Runs Up Your Arsenal's rooms on the real pipeline: who hosts when the host goes, how a newcomer
 * is let in, a running match, game slots, and which builds may play together.
 */

public class MatchFlowTests {
    private static final String FAMILY = "rac3-60-1";
    private static final int PROTOCOL = 2;

    private final List<Client> clients = new ArrayList<>();

    /**
     * Disconnects every client, which also ends their parties.
     */

    @AfterEach
    public void closeClients() {
        for (Client client : clients) client.channel.close();

        // What dropped there would wait for a sweep.
        PartyController.sweep(Clock.now() + 3_600_000L);
    }

    /**
     * Connects a new client of the game: it reads slots, keeps alive and says what it plays.
     * @param name The display name.
     * @return The greeted client.
     */

    private Client connect(String name) {
        return connect(name, NetworkConstants.CLIENT_SLOTS | NetworkConstants.CLIENT_KEEPS_ALIVE, PROTOCOL, 8);
    }

    /**
     * Connects a client with the given HELLO.
     * @param name The display name.
     * @param bits The client bits.
     * @param protocol The relay protocol.
     * @param width The widest room its game shows.
     * @return The greeted client.
     */

    private Client connect(String name, int bits, int protocol, int width) {
        Client client = new Client();

        clients.add(client);
        client.send(new HelloPacket("0.1.0", name, bits, protocol, "test-build", DiscRegion.PAL, width));
        client.readGreeting();

        return client;
    }

    /**
     * Builds a party request of the game's family with the given fields after it.
     * @param opcode CREATE, JOIN or FIND.
     * @param before The fields ahead of the family: description or code, or none.
     * @param after The bytes after the family: players, then for CREATE the size.
     * @return The request.
     */

    private static PartyPacket request(Opcodes.Party opcode, String before, int... after) {
        PartyPacket packet = new PartyPacket(opcode);

        // FIND has nothing ahead of its family.
        if (before != null) packet.writeString(before);

        packet.writeString(FAMILY);

        for (int value : after) packet.writeUnsignedByte(value);

        return packet;
    }

    /**
     * Creates a party of the game's family.
     * @param host The host.
     * @param after Players, then size.
     * @return The join code.
     */

    private static String create(Client host, int... after) {
        host.send(request(Opcodes.Party.CREATE, "Room", after));

        String code = host.receiveParty(Opcodes.Party.INFO).readString();

        host.receiveParty(Opcodes.Party.SLOTS);

        return code;
    }

    /**
     * Joins and reads what the newcomer is sent.
     * @param joiner The newcomer.
     * @param code The join code.
     * @param after Players.
     */

    private static void join(Client joiner, String code, int... after) {
        joiner.send(request(Opcodes.Party.JOIN, code, after));
        joiner.receiveParty(Opcodes.Party.INFO);
        joiner.receiveParty(Opcodes.Party.SLOTS);
    }

    /**
     * Reads a JOINED with a slot, then the SLOTS after it.
     * @param member A member that reads slots.
     * @return The newcomer's id and slot.
     */

    private static int[] readJoined(Client member) {
        InputBuffer joined = member.receiveParty(Opcodes.Party.JOINED);
        int id = joined.readInt();

        joined.readString();

        int slot = joined.readUnsignedByte();

        member.receiveParty(Opcodes.Party.SLOTS);

        return new int[] {id, slot};
    }

    /**
     * Builds the host's STATE.
     * @param state The match's state.
     * @param flags The flag bits.
     * @return The request.
     */

    private static PartyPacket state(MatchState state, int flags) {
        PartyPacket packet = new PartyPacket(Opcodes.Party.STATE);

        packet.writeUnsignedByte(state.ordinal());
        packet.writeUnsignedByte(flags);

        return packet;
    }

    /**
     * Builds a LOADING.
     * @param seconds The silence it asks for.
     * @return The request.
     */

    private static OutgoingPacket loading(int seconds) {
        PartyPacket packet = new PartyPacket(Opcodes.Party.LOADING);

        packet.writeShort((short) seconds);

        return packet;
    }

    /**
     * Reads an error and the detail after it.
     * @param client The client refused.
     * @param reason The reason expected.
     * @return The detail.
     */

    private static String readError(Client client, Opcodes.Error reason) {
        InputBuffer error = client.receive(Packets.ERROR);

        Assertions.assertEquals(reason, Opcodes.Error.get(error.readUnsignedByte()));

        return error.readString();
    }

    @Nested
    @DisplayName("Wire Tests")
    class WireTests {

        @Test
        @DisplayName("The new opcodes keep their numbers")
        public void testOrdinals() {
            Assertions.assertEquals(15, Opcodes.Party.STATE.ordinal());
            Assertions.assertEquals(16, Opcodes.Party.LOADING.ordinal());
            Assertions.assertEquals(1, MatchState.STARTED.ordinal());
            Assertions.assertEquals(2, DiscRegion.NTSC_U.ordinal());
        }

        @Test
        @DisplayName("A name with a control character closes the connection")
        public void testControlName() {
            Client client = new Client();

            clients.add(client);
            client.send(new HelloPacket("0.1.0", "Rat\nchet"));

            Assertions.assertFalse(client.channel.isActive());
        }
    }

    @Nested
    @DisplayName("Join Tests")
    class JoinTests {

        @Test
        @DisplayName("A newcomer gets its members and slots first, the others its slot with its name")
        public void testOrder() {
            Client host = connect("Ratchet");
            String code = create(host);
            Client member = connect("Clank");

            member.send(request(Opcodes.Party.JOIN, code));

            InputBuffer info = member.receiveParty(Opcodes.Party.INFO);

            info.readString();
            Assertions.assertEquals(host.id, info.readInt());
            Assertions.assertEquals(2, info.readUnsignedByte());

            Map<Integer, Integer> slots = new HashMap<>();
            InputBuffer slotList = member.receiveParty(Opcodes.Party.SLOTS);
            int count = slotList.readUnsignedByte();

            for (int i = 0; i < count; i++) slots.put(slotList.readInt(), slotList.readUnsignedByte());

            Assertions.assertEquals(Map.of(host.id, 0, member.id, 1), slots);
            member.assertSilent();

            Assertions.assertArrayEquals(new int[] {member.id, 1}, readJoined(host));
            host.assertSilent();

            // Discard malformed frames without breaking the next directed replay.
            host.send(new RelayPacket(member.id, new byte[] {2, 1}));
            host.send(new RelayPacket(member.id, new byte[] {10}));
            member.assertSilent();
            host.send(new RelayPacket(member.id, new byte[] {8}));
            Assertions.assertEquals(1, member.receiveRelays().size());
        }

        @Test
        @DisplayName("A room counts game slots: a console with two players fills two")
        public void testPlayers() {
            Client host = connect("Ratchet");
            String code = create(host, 2, 4);
            Client pair = connect("Clank");
            Client third = connect("Qwark");

            join(pair, code, 2);
            readJoined(host);

            third.send(request(Opcodes.Party.JOIN, code, 1));
            Assertions.assertEquals(Opcodes.Error.PARTY_FULL, third.receiveError());

            Client viewer = connect("Skrunch");
            PartyPacket list = new PartyPacket(Opcodes.Party.LIST, FAMILY);

            viewer.send(list);
            Assertions.assertEquals(0, viewer.receiveParty(Opcodes.Party.LIST).readUnsignedByte());
        }

        @Test
        @DisplayName("A host asks for fewer slots than its family holds, never more")
        public void testSize() {
            Client host = connect("Ratchet");
            Client viewer = connect("Clank");

            create(host, 1, 30);
            viewer.send(new PartyPacket(Opcodes.Party.LIST, FAMILY));

            InputBuffer listing = viewer.receiveParty(Opcodes.Party.LIST);

            Assertions.assertEquals(1, listing.readUnsignedByte());
            listing.readString();
            listing.readString();
            Assertions.assertEquals(1, listing.readUnsignedByte());
            Assertions.assertEquals(Constants.getPartySize(FAMILY), listing.readUnsignedByte());
        }
    }

    @Nested
    @DisplayName("Match Tests")
    class MatchTests {

        @Test
        @DisplayName("A started match takes nobody, is not listed or found, until the host lets it")
        public void testStarted() {
            Client host = connect("Ratchet");
            String code = create(host);
            Client late = connect("Clank");

            host.send(state(MatchState.STARTED, 0));

            late.send(request(Opcodes.Party.JOIN, code));
            Assertions.assertEquals(Opcodes.Error.MATCH_STARTED, late.receiveError());

            late.send(new PartyPacket(Opcodes.Party.LIST, FAMILY));
            Assertions.assertEquals(0, late.receiveParty(Opcodes.Party.LIST).readUnsignedByte());

            // Between rounds the host lets newcomers in.
            host.send(state(MatchState.STARTED, NetworkConstants.STATE_ADMITS_JOINS));
            join(late, code);
            readJoined(host);
        }

        @Test
        @DisplayName("Only the host says where its match stands")
        public void testHostOnly() {
            Client host = connect("Ratchet");
            String code = create(host);
            Client member = connect("Clank");

            join(member, code);
            readJoined(host);

            member.send(state(MatchState.STARTED, 0));
            Assertions.assertEquals(Opcodes.Error.NOT_HOST, member.receiveError());
        }

        @Test
        @DisplayName("A leaver's slot stays retired while the match runs, and frees in staging")
        public void testRetired() {
            Client host = connect("Ratchet");
            String code = create(host);
            Client first = connect("Clank");
            Client second = connect("Qwark");

            join(first, code);
            readJoined(host);
            join(second, code);
            readJoined(host);
            readJoined(first);

            host.send(state(MatchState.STARTED, NetworkConstants.STATE_ADMITS_JOINS));
            first.send(new PartyPacket(Opcodes.Party.LEAVE));
            host.receiveParty(Opcodes.Party.LEFT);
            host.receiveParty(Opcodes.Party.SLOTS);

            Client third = connect("Skrunch");

            join(third, code);
            Assertions.assertEquals(3, readJoined(host)[1]);

            host.send(state(MatchState.STAGING, 0));
            third.send(new PartyPacket(Opcodes.Party.LEAVE));
            host.receiveParty(Opcodes.Party.LEFT);
            host.receiveParty(Opcodes.Party.SLOTS);

            Client fourth = connect("Nefarious");

            join(fourth, code);
            Assertions.assertEquals(1, readJoined(host)[1]);
        }
    }

    @Nested
    @DisplayName("Compatibility Tests")
    class CompatibilityTests {

        @Test
        @DisplayName("Another relay protocol is refused, and an older client is one")
        public void testProtocol() {
            Client host = connect("Ratchet");
            String code = create(host);
            Client other = connect("Clank", NetworkConstants.CLIENT_SLOTS, PROTOCOL + 1, 8);
            Client old = new Client();

            clients.add(old);
            old.hello("Qwark");

            other.send(request(Opcodes.Party.JOIN, code));
            Assertions.assertEquals("protocol " + PROTOCOL, readError(other, Opcodes.Error.INCOMPATIBLE));

            old.send(request(Opcodes.Party.JOIN, code));
            Assertions.assertEquals("protocol " + PROTOCOL, readError(old, Opcodes.Error.INCOMPATIBLE));
        }

        @Test
        @DisplayName("A game that shows fewer slots than the room is refused")
        public void testWidth() {
            Client host = connect("Ratchet");
            String code = create(host);
            Client narrow = connect("Clank", NetworkConstants.CLIENT_SLOTS, PROTOCOL, 4);

            narrow.send(request(Opcodes.Party.JOIN, code));
            Assertions.assertEquals("width 8", readError(narrow, Opcodes.Error.INCOMPATIBLE));
        }

        @Test
        @DisplayName("Older clients still play together, as before")
        public void testOlder() {
            Client host = new Client();
            Client member = new Client();

            clients.add(host);
            clients.add(member);
            host.hello("Ratchet");
            member.hello("Clank");

            member.join(host.create(), 2);
            host.receiveParty(Opcodes.Party.JOINED);
            host.assertSilent();
        }
    }

    @Nested
    @DisplayName("Host Tests")
    class HostTests {

        /**
         * Builds a party of three in the game's family, its queues empty.
         * @return The host, then the members in slot order.
         */

        private Client[] trio() {
            Client host = connect("Ratchet");
            String code = create(host);
            Client first = connect("Clank");
            Client second = connect("Qwark");

            join(first, code);
            readJoined(host);
            join(second, code);
            readJoined(host);
            readJoined(first);

            return new Client[] {host, first, second};
        }

        /**
         * Reads who hosts now.
         * @param client A member.
         * @param id The new host expected.
         */

        private void assertHost(Client client, int id) {
            Assertions.assertEquals(id, client.receiveParty(Opcodes.Party.HOST_CHANGED).readInt());
        }

        @Test
        @DisplayName("A host that leaves naming nobody is followed by the lowest slot, then the others hear it left")
        public void testLeave() {
            Client[] party = trio();

            party[0].send(new PartyPacket(Opcodes.Party.LEAVE));

            for (Client member : List.of(party[1], party[2])) {
                assertHost(member, party[1].id);
                Assertions.assertEquals(party[0].id, member.receiveParty(Opcodes.Party.LEFT).readInt());
                member.receiveParty(Opcodes.Party.SLOTS);
            }

            // The party goes on, and its new host has the say.
            party[1].send(state(MatchState.STARTED, 0));
            party[1].assertSilent();
        }

        @Test
        @DisplayName("A host that names its successors is followed by its first choice")
        public void testSuccessors() {
            Client[] party = trio();
            PartyPacket successors = new PartyPacket(Opcodes.Party.HOST_CHANGED);

            successors.writeUnsignedByte(0);
            successors.writeUnsignedByte(1);
            successors.writeInt(party[2].id);
            party[0].send(successors);
            party[0].channel.close();

            assertHost(party[1], party[2].id);
            assertHost(party[2], party[2].id);
        }

        @Test
        @DisplayName("A keep-alive host gone quiet is replaced, not the party ended")
        public void testQuietHost() {
            Client[] party = trio();

            // The members are loading, so only the host is silent too long.
            party[1].send(loading(90));
            party[2].send(loading(90));
            PartyController.sweep(Clock.now() + Constants.KEEP_ALIVE_IDLE_SECONDS * 1000L + 1000L);

            Assertions.assertFalse(party[0].channel.isActive());

            for (Client member : List.of(party[1], party[2])) {
                assertHost(member, party[1].id);
                Assertions.assertEquals(party[0].id, member.receiveParty(Opcodes.Party.LEFT).readInt());
                member.receiveParty(Opcodes.Party.SLOTS);
                member.assertSilent();
            }
        }

        @Test
        @DisplayName("A member loading a map stays past the idle limit, until its load runs out")
        public void testLoading() {
            Client[] party = trio();
            long now = Clock.now();

            party[1].send(loading(60));
            party[0].send(new com.openrac.net.packets.out.TimePacket(0L));
            party[2].send(new com.openrac.net.packets.out.TimePacket(0L));
            party[0].receive(Packets.TIME);
            party[2].receive(Packets.TIME);

            // Inside its load the loader stays, however long it is silent.
            PartyController.sweep(now + Constants.KEEP_ALIVE_IDLE_SECONDS * 1000L - 1000L);
            Assertions.assertTrue(party[1].channel.isActive());

            PartyController.sweep(now + 45_000L);
            Assertions.assertTrue(party[1].channel.isActive());

            PartyController.sweep(now + 61_000L + Constants.KEEP_ALIVE_IDLE_SECONDS * 1000L);
            Assertions.assertFalse(party[1].channel.isActive());
        }
    }
}
