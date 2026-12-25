package com.openrac.server.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.admin.AdminAction;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.moderation.GameModeration;
import com.openrac.common.net.packets.out.ChatPacket;
import com.openrac.common.net.packets.out.DataPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.server.Client;
import com.openrac.server.ClientTestCase;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.PartyConstants;

import java.util.List;
import java.util.Locale;

/**
 * Checks opening a party, what its members are told, its description and the match in it.
 */

@DisplayName("Party Controller Tests")
class PartyControllerTests extends ClientTestCase {
    @Nested
    @DisplayName("Scenario Tests")
    class ScenarioTests {
        @Test
        @DisplayName("Create, join, chat, forward data, then the host leaves")
        void testPartyFlow() {
            Client host = connect("Ratchet");
            Client first = connect("Clank");
            Client second = connect("Qwark");

            String code = host.create();

            Assertions.assertEquals(PartyConstants.CODE_LENGTH, code.length());

            // Codes are typed by players, so case is ignored.
            first.join(code.toLowerCase(Locale.ROOT), 2);

            InputBuffer joined = host.receiveParty(Opcodes.Party.JOINED);

            Assertions.assertEquals(first.id, joined.readInt());
            Assertions.assertEquals("Clank", joined.readString());

            second.join(code, 3);
            host.receiveParty(Opcodes.Party.JOINED);
            first.receiveParty(Opcodes.Party.JOINED);

            // Chat reaches every member, the sender included.
            first.send(new ChatPacket("Hello"));

            for (Client client : List.of(host, first, second)) {
                InputBuffer chat = client.receive(Packets.CHAT);

                Assertions.assertEquals(first.id, chat.readInt());
                Assertions.assertEquals("Hello", chat.readString());
            }

            // A member's data goes to the host only, whatever its target.
            first.send(new DataPacket(second.id, new byte[] { 1, 2 }));

            InputBuffer toHost = host.receive(Packets.DATA);

            Assertions.assertEquals(first.id, toHost.readInt());
            Assertions.assertArrayEquals(new byte[] { 1, 2 }, toHost.readRemainingBytes());
            second.assertSilent();

            // The host's broadcast reaches every member but the host.
            host.send(new DataPacket(NetworkConstants.BROADCAST, new byte[] { 3 }));

            for (Client client : List.of(first, second)) {
                InputBuffer data = client.receive(Packets.DATA);

                Assertions.assertEquals(host.id, data.readInt());
                Assertions.assertArrayEquals(new byte[] { 3 }, data.readRemainingBytes());
            }

            host.assertSilent();

            // A targeted send reaches that member alone.
            host.send(new DataPacket(second.id, new byte[] { 4 }));

            Assertions.assertArrayEquals(new byte[] { 4 }, readData(second));
            first.assertSilent();

            // A member leaving is announced to those who stay.
            second.send(new PartyPacket(Opcodes.Party.LEAVE));

            Assertions.assertEquals(second.id, host.receiveParty(Opcodes.Party.LEFT).readInt());
            Assertions.assertEquals(second.id, first.receiveParty(Opcodes.Party.LEFT).readInt());

            // The host leaving ends the party for everyone.
            host.send(new PartyPacket(Opcodes.Party.LEAVE));

            first.receiveParty(Opcodes.Party.END);
            Assertions.assertFalse(PartyController.exists(code));

            first.send(new ChatPacket("Anyone?"));

            Assertions.assertEquals(Opcodes.Error.NOT_IN_PARTY, first.receiveError());
        }

        @Test
        @DisplayName("A host disconnecting ends the party")
        void testHostDisconnect() {
            Client host = connect("Ratchet");
            Client member = connect("Clank");
            String code = host.create();

            member.join(code, 2);

            host.channel.close();

            member.receiveParty(Opcodes.Party.END);
            Assertions.assertFalse(PartyController.exists(code));
        }
    }

    @Nested
    @DisplayName("Description Tests")
    class DescriptionTests {
        @Test
        @DisplayName("A created party's description comes back in its info")
        void testDescriptionInInfo() {
            Client host = connect("Ratchet");

            host.send(new PartyPacket(Opcodes.Party.CREATE, "Chill run"));

            Assertions.assertEquals("Chill run", readInfoDescription(host.receiveParty(Opcodes.Party.INFO), 1));
        }

        @Test
        @DisplayName("An empty body or empty description means no description")
        void testEmptyDescription() {
            Client older = connect("Ratchet");
            Client newer = connect("Clank");

            older.send(new PartyPacket(Opcodes.Party.CREATE));
            newer.send(new PartyPacket(Opcodes.Party.CREATE, ""));

            Assertions.assertEquals("", readInfoDescription(older.receiveParty(Opcodes.Party.INFO), 1));
            Assertions.assertEquals("", readInfoDescription(newer.receiveParty(Opcodes.Party.INFO), 1));
        }

        @Test
        @DisplayName("Only printable ASCII is kept, then the ends are trimmed")
        void testSanitising() {
            Client host = connect("Ratchet");

            // Control characters, a tab, non-ASCII letters and an emoji all go.
            host.send(new PartyPacket(Opcodes.Party.CREATE, "  \u0001Hi\tthere \u00e9\u00fc\ud83d\ude00 all\u007f\n  "));

            Assertions.assertEquals("Hithere  all", readInfoDescription(host.receiveParty(Opcodes.Party.INFO), 1));
        }

        @Test
        @DisplayName("A description is cut to the limit")
        void testOverlong() {
            Client host = connect("Ratchet");

            host.send(new PartyPacket(Opcodes.Party.CREATE, "x".repeat(PartyConstants.MAX_DESCRIPTION_LENGTH + 20)));

            Assertions.assertEquals("x".repeat(PartyConstants.MAX_DESCRIPTION_LENGTH), readInfoDescription(host.receiveParty(Opcodes.Party.INFO), 1));
        }

        @Test
        @DisplayName("Info to a joining member ends with the description after the members")
        void testJoinInfoDescription() {
            Client host = connect("Ratchet");
            Client member = connect("Clank");

            host.send(new PartyPacket(Opcodes.Party.CREATE, "Chill run"));

            String code = host.receiveParty(Opcodes.Party.INFO).readString();

            member.send(new PartyPacket(Opcodes.Party.JOIN, code));

            InputBuffer info = member.receiveParty(Opcodes.Party.INFO);

            Assertions.assertEquals("Chill run", readInfoDescription(info, 2));
        }

        @Test
        @DisplayName("A party made by match finding has an empty description")
        void testFindDescription() {
            Client finder = connect("Ratchet");

            finder.send(new PartyPacket(Opcodes.Party.FIND));

            Assertions.assertEquals("", readInfoDescription(finder.receiveParty(Opcodes.Party.INFO), 1));
        }
    }

    @Nested
    @DisplayName("Size Tests")
    class SizeTests {
        @Test
        @DisplayName("A host asks for fewer slots than its game shows, never more")
        void testSize() {
            Client host = connectModern("Ratchet");
            Client viewer = connectModern("Clank");

            createRoom(host, 1, 30);
            viewer.send(new PartyPacket(Opcodes.Party.LIST, FAMILY));

            InputBuffer listing = viewer.receiveParty(Opcodes.Party.LIST);

            Assertions.assertEquals(1, listing.readUnsignedByte());
            listing.readString();
            listing.readString();
            Assertions.assertEquals(1, listing.readUnsignedByte());
            Assertions.assertEquals(WIDTH, listing.readUnsignedByte());
        }

        @Test
        @DisplayName("A room is as wide as its host's game, and as the disc's when that says nothing")
        void testWidths() {
            // Older builds end their HELLO before the width.
            Assertions.assertEquals(OnlineGame.UP_YOUR_ARSENAL.getSlots(), getSize(connect("Ratchet"), FAMILY));
            Assertions.assertEquals(OnlineGame.UP_YOUR_ARSENAL.getSlots(), getSize(connect("Clank"), "rac3-pal-1"));

            for (int width : new int[] {OnlineGame.UP_YOUR_ARSENAL.getSlots(), 16, 17, WIDTH})
                Assertions.assertEquals(width, getSize(connectModern("Qwark", CapabilityConstants.CLIENT_KEEPS_ALIVE, PROTOCOL, width), FAMILY));

            // The other games' rooms stay as they were.
            Assertions.assertEquals(PartyConstants.MAX_PARTY_SIZE, getSize(connect("Angela"), RAC1));
        }

        /**
         * @param host A client without a party.
         * @param family Its game family.
         * @return The slots of the party it opens.
         */

        private int getSize(Client host, String family) {
            createRoom(host, "Room", family);

            return SessionController.get(host.id).getParty().getSize();
        }

        @Test
        @DisplayName("Every Up Your Arsenal family holds twenty-four players")
        void testRatchet3Sizes() {
            for (String family : List.of("rac3-60-1", "rac3-pal-1", "rac3-ntsc-1")) Assertions.assertEquals(24, PartyConstants.getPartySize(family));
        }
    }

    @Nested
    @DisplayName("Panel Tests")
    class PanelTests {
        @Test
        @DisplayName("Closing a room tells its players before their mutes in it end")
        void testClose() {
            Client host = connect("Ratchet");
            Client member = connect("Clank");
            String code = host.create();

            member.join(code, 2);
            host.receiveParty(Opcodes.Party.JOINED);

            Session muted = SessionController.get(member.id);
            muted.getClient().setExtensions(CapabilityConstants.EXT_ADMIN | CapabilityConstants.EXT_VOICE_MUTE);
            muted.getParty().getSanctions().mute(muted, true);
            Assertions.assertEquals(-1, readMute(member));

            Assertions.assertEquals("OK", PartyController.moderate(new AdminCommand(0, AdminAction.CLOSE, 0, code, 0, "", null, null)));

            host.receiveParty(Opcodes.Party.END);
            member.receiveParty(Opcodes.Party.END);
            Assertions.assertEquals(0, readMute(member));
            Assertions.assertFalse(PartyController.exists(code));
            Assertions.assertNull(muted.getParty());
        }

        @Test
        @DisplayName("A room that already ended is not found")
        void testUnknownRoom() {
            Assertions.assertEquals("ROOM_NOT_FOUND", PartyController.moderate(new AdminCommand(0, AdminAction.CLOSE, 0, "GONE", 0, "", null, null)));
        }

        /**
         * @param client A client that was sent a voice mute.
         * @return How many seconds it lasts, -1 without an end.
         */

        private static int readMute(Client client) {
            InputBuffer payload = client.receive(Packets.GAME_ADMIN);

            Assertions.assertEquals(GameModeration.Command.VOICE_MUTE.ordinal(), payload.readUnsignedByte());

            return payload.readInt();
        }
    }

    /**
     * @param client The member data was forwarded to.
     * @return The data, without its sender.
     */

    private static byte[] readData(Client client) {
        InputBuffer payload = client.receive(Packets.DATA);

        payload.readInt();

        return payload.readRemainingBytes();
    }

    /**
     * Reads a whole INFO payload and checks its member count.
     * @param info The INFO payload.
     * @param members How many members the party has.
     * @return The description after the members.
     */

    private static String readInfoDescription(InputBuffer info, int members) {
        info.readString();
        info.readInt();

        Assertions.assertEquals(members, info.readUnsignedByte());

        for (int i = 0; i < members; i++) {
            info.readInt();
            info.readString();
        }

        String description = info.readString();

        Assertions.assertEquals(0, info.size());

        return description;
    }
}
