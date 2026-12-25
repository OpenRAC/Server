package com.openrac.common.net;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.datagrams.Datagrams;
import com.openrac.common.net.datagrams.OutgoingDatagram;
import com.openrac.common.net.netty.PacketChannelInitializer;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.model.admin.AdminOpcode;
import com.openrac.common.net.packets.model.moderation.GameModeration;
import com.openrac.common.net.packets.model.moderation.GameOperation;
import com.openrac.common.net.packets.model.party.GameResult;
import com.openrac.common.net.packets.out.AccountPacket;
import com.openrac.common.net.packets.out.ChatPacket;
import com.openrac.common.net.packets.out.DataPacket;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.net.packets.out.HelloPacket;
import com.openrac.common.net.packets.out.HubPacket;
import com.openrac.common.net.packets.out.MapsPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.net.packets.out.RegisterPacket;
import com.openrac.common.net.packets.out.ServersPacket;
import com.openrac.common.net.packets.out.TimePacket;
import com.openrac.common.net.packets.out.UdpPacket;
import com.openrac.common.net.packets.values.MapRefusal;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.MenuConstants;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.system.constants.ResultConstants;
import com.openrac.common.system.constants.RoomConstants;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;

/**
 * Sends every packet through the real pipeline's encoders and back through its decoders.
 */

public class PacketCodecTests {

    /**
     * Encodes a packet into a frame, decodes the frame and checks the packet id.
     * @param packet The packet to send through.
     * @param expected The packet id the frame should start with.
     * @return The payload after the packet id.
     */

    private static InputBuffer roundTrip(OutgoingPacket packet, Packets expected) {
        EmbeddedChannel channel = createChannel();

        Assertions.assertTrue(channel.writeOutbound(packet));

        // The prepender sends the length and the packet as two buffers.
        ByteBuf length = channel.readOutbound();
        ByteBuf body = channel.readOutbound();

        Assertions.assertEquals(packet.size(), length.getInt(0));
        Assertions.assertEquals(packet.size(), body.readableBytes());
        Assertions.assertTrue(channel.writeInbound(Unpooled.wrappedBuffer(length, body)));

        ByteBuffer buffer = channel.readInbound();
        InputBuffer payload = new InputBuffer(buffer);

        Assertions.assertEquals(expected, Packets.getFromByte(payload.readUnsignedByte()));

        return payload;
    }

    /**
     * @return A channel with the shared pipeline and nothing after it.
     */

    private static EmbeddedChannel createChannel() {
        EmbeddedChannel channel = new EmbeddedChannel();

        new PacketChannelInitializer() {
            /**
             * Adds nothing: the tests read the shared codecs' output.
             * @param pipeline The channel pipeline being built.
             */

            @Override
            protected void addLastHandlers(ChannelPipeline pipeline) {}
        }.initPipeline(channel.pipeline());

        return channel;
    }

    @Nested
    @DisplayName("Hello Tests")
    class HelloTests {

        /**
         * Keeps service traffic, room policy and signed results independently negotiable.
         */

        @Test
        @DisplayName("The integrated packet ids and HELLO extensions match the client contract")
        public void testIntegratedWireValues() {
            Assertions.assertEquals(Packets.RESULTS, Packets.getFromByte(25));
            Assertions.assertEquals(Packets.ADMIN, Packets.getFromByte(26));
            Assertions.assertEquals(32, CapabilityConstants.EXT_FILTERS);
            Assertions.assertEquals(16, CapabilityConstants.EXT_RESULTS);
            Assertions.assertEquals(1024, CapabilityConstants.EXT_FAIRPLAY);

            Assertions.assertEquals(16, RoomConstants.LIST_TRUSTED);
            Assertions.assertEquals(32, RoomConstants.LIST_ROWS);
            Assertions.assertEquals(512, RoomConstants.LIST_ADVERT_BYTES);
            Assertions.assertEquals(2048, ResultConstants.RESULT_LIMIT);
            Assertions.assertEquals(32768, MenuConstants.MAX_UI_LENGTH);

            int discovery = CapabilityConstants.EXT_FILTERS | CapabilityConstants.EXT_RESULTS;
            int movement = CapabilityConstants.EXT_SECURE_UDP | CapabilityConstants.EXT_RELAY_STATE;
            Assertions.assertEquals(48, discovery);
            int base = discovery | movement | CapabilityConstants.EXT_VOICE | CapabilityConstants.EXT_PING | CapabilityConstants.EXT_FAIRPLAY;
            Assertions.assertEquals(1087, base);
            Assertions.assertEquals(8192, CapabilityConstants.EXT_VOICE_MUTE);
            Assertions.assertEquals(16384, CapabilityConstants.EXT_QUICK_MATCH);
            Assertions.assertEquals(32767, base | CapabilityConstants.EXT_NOTICES | CapabilityConstants.EXT_ROOMS | CapabilityConstants.EXT_ADMIN
                    | CapabilityConstants.EXT_INVITES | CapabilityConstants.EXT_SCORE_PING | CapabilityConstants.EXT_MODERATOR
                    | CapabilityConstants.EXT_VOICE_MUTE | CapabilityConstants.EXT_QUICK_MATCH);
            Assertions.assertEquals(128, CapabilityConstants.OFFER_QUICK_MATCH);
            Assertions.assertEquals(32, RoomConstants.LIST_SUITS);
        }

        @Test
        @DisplayName("Native PARTY, RESULTS, UI and moderation tables keep their wire order")
        public void testNativeTables() {
            Assertions.assertEquals(8, Opcodes.Hub.NAME_SNAPSHOT.ordinal());
            Assertions.assertEquals(11, GameModeration.Command.VOICE_MUTE.ordinal());
            Assertions.assertEquals(14, AdminOpcode.WEB.ordinal());
            Assertions.assertEquals(15, AdminOpcode.REMOVE_NAME.ordinal());
            Assertions.assertEquals(24, Opcodes.Error.ADDRESS_LIMIT.ordinal());
            Assertions.assertEquals("[CREATE, JOIN, LEAVE, INFO, JOINED, LEFT, END, FIND, LIST, HOST_CHANGED, RESUME, KICK, KICKED, ADVERT, SLOTS, STATE, "
                    + "LOADING, CREATE2, JOIN2, LIST2, CHANNEL2, RESERVED, ACTION, RECEIPT, EVIDENCE, ROLES]", java.util.Arrays.toString(Opcodes.Party.values()));
            Assertions.assertEquals("[START, CHECKPOINT, FINAL, SIGNED_RESULT, ACK, INDEX]", java.util.Arrays.toString(Opcodes.Results.values()));
            Assertions.assertEquals("[GET, DESCRIPTION, ACTION, NOTICE]", java.util.Arrays.toString(Opcodes.Ui.values()));
            Assertions.assertEquals("[KICK, MUTE_CHAT, MUTE_VOICE, BAN_KEY, BAN_DEVICE, BAN_PREFIX, REPORT, GRANT, REVOKE, LOCAL_AUDIT]",
                    java.util.Arrays.toString(GameOperation.values()));
        }

        @Test
        @DisplayName("Custom maps keep their packet id, extension bit, opcodes and reasons")
        public void testMapsTables() {
            Assertions.assertEquals(Packets.MAPS, Packets.getFromByte(32));
            Assertions.assertEquals(65536, CapabilityConstants.EXT_MAPS);
            Assertions.assertEquals("[OFFER, ROOM_MAP, PROGRESS, MEMBER, GET, DATA, REFUSED]", Arrays.toString(Opcodes.Maps.values()));
            Assertions.assertEquals("[NONE, TICKET, NO_SUCH_MAP, BUSY, TOO_FAST]", Arrays.toString(MapRefusal.values()));
        }

        @Test
        @DisplayName("Maps packets put their fields in the order of the protocol")
        public void testMapsFields() {
            Assertions.assertArrayEquals(new byte[] {32, 1, 0, 0, 0, 5, 1, 2}, new MapsPacket(5, 258).toByteArray());
            Assertions.assertArrayEquals(new byte[] {32, 3, 0, 0, 0, 6, (byte) 200}, MapsPacket.createMember(6, 200).toByteArray());
            Assertions.assertArrayEquals(new byte[] {32, 5, 0, 0, 0, 1, 8, 9}, MapsPacket.createData(new byte[] {7, 8, 9, 10}, 1, 2).toByteArray());
            Assertions.assertArrayEquals(new byte[] {32, 6, 3}, new MapsPacket(MapRefusal.BUSY).toByteArray());
        }

        @Test
        @DisplayName("Client hello carries the version and name")
        public void testClientHello() {
            InputBuffer payload = roundTrip(new HelloPacket("0.1.0", "Ratchet"), Packets.HELLO);

            Assertions.assertEquals("0.1.0", payload.readString());
            Assertions.assertEquals("Ratchet", payload.readString());
            Assertions.assertEquals(0, payload.size());
        }

        @Test
        @DisplayName("Server hello carries the session id")
        public void testServerHello() {
            InputBuffer payload = roundTrip(new HelloPacket(42), Packets.HELLO);

            Assertions.assertEquals(42, payload.readInt());
            Assertions.assertEquals(0, payload.size());
        }
    }

    @Nested
    @DisplayName("Party Tests")
    class PartyTests {

        @Test
        @DisplayName("Opcodes without a payload carry only the opcode")
        public void testBareOpcodes() {
            for (Opcodes.Party opcode : new Opcodes.Party[] { Opcodes.Party.CREATE, Opcodes.Party.LEAVE, Opcodes.Party.END, Opcodes.Party.FIND, Opcodes.Party.LIST }) {
                InputBuffer payload = roundTrip(new PartyPacket(opcode), Packets.PARTY);

                Assertions.assertEquals(opcode, Opcodes.Party.get(payload.readUnsignedByte()));
                Assertions.assertEquals(0, payload.size());
            }
        }

        @Test
        @DisplayName("Join carries the code")
        public void testJoin() {
            InputBuffer payload = roundTrip(new PartyPacket(Opcodes.Party.JOIN, "ABC234"), Packets.PARTY);

            Assertions.assertEquals(Opcodes.Party.JOIN, Opcodes.Party.get(payload.readUnsignedByte()));
            Assertions.assertEquals("ABC234", payload.readString());
            Assertions.assertEquals(0, payload.size());
        }

        @Test
        @DisplayName("Create carries the description")
        public void testCreateDescription() {
            InputBuffer payload = roundTrip(new PartyPacket(Opcodes.Party.CREATE, "Chill run"), Packets.PARTY);

            Assertions.assertEquals(Opcodes.Party.CREATE, Opcodes.Party.get(payload.readUnsignedByte()));
            Assertions.assertEquals("Chill run", payload.readString());
            Assertions.assertEquals(0, payload.size());
        }

        @Test
        @DisplayName("An empty description is written as the empty string marker")
        public void testEmptyDescription() {
            InputBuffer payload = roundTrip(new PartyPacket(Opcodes.Party.CREATE, ""), Packets.PARTY);

            payload.readUnsignedByte();
            Assertions.assertEquals(-1, payload.buffer().getShort(payload.buffer().position()));
            Assertions.assertEquals("", payload.readString());
            Assertions.assertEquals(0, payload.size());
        }

        @Test
        @DisplayName("Left carries the session id")
        public void testLeft() {
            InputBuffer payload = roundTrip(new PartyPacket(Opcodes.Party.LEFT, 7), Packets.PARTY);

            Assertions.assertEquals(Opcodes.Party.LEFT, Opcodes.Party.get(payload.readUnsignedByte()));
            Assertions.assertEquals(7, payload.readInt());
            Assertions.assertEquals(0, payload.size());
        }

        @Test
        @DisplayName("Info and joined carry their serialized data unchanged")
        public void testSerializedData() {
            for (Opcodes.Party opcode : new Opcodes.Party[] { Opcodes.Party.INFO, Opcodes.Party.JOINED }) {
                OutputBuffer data = new OutputBuffer();

                data.writeInt(3);
                data.writeString("Clank");

                InputBuffer payload = roundTrip(new PartyPacket(opcode, data), Packets.PARTY);

                Assertions.assertEquals(opcode, Opcodes.Party.get(payload.readUnsignedByte()));
                Assertions.assertEquals(3, payload.readInt());
                Assertions.assertEquals("Clank", payload.readString());
                Assertions.assertEquals(0, payload.size());
            }
        }

        @Test
        @DisplayName("Another game's refusal carries the party's family after its reason")
        public void testOtherGame() {
            InputBuffer payload = roundTrip(new ErrorPacket(Opcodes.Error.OTHER_GAME, "rac2-ntsc-1"), Packets.ERROR);

            Assertions.assertEquals(6, Opcodes.Error.OTHER_GAME.ordinal());
            Assertions.assertEquals(Opcodes.Error.OTHER_GAME, Opcodes.Error.get(payload.readUnsignedByte()));
            Assertions.assertEquals("rac2-ntsc-1", payload.readString());
            Assertions.assertEquals(0, payload.size());
        }
    }

    @Nested
    @DisplayName("Chat Tests")
    class ChatTests {

        @Test
        @DisplayName("Client chat carries the message")
        public void testClientChat() {
            InputBuffer payload = roundTrip(new ChatPacket("Héllo, Veldin"), Packets.CHAT);

            Assertions.assertEquals("Héllo, Veldin", payload.readString());
            Assertions.assertEquals(0, payload.size());
        }

        @Test
        @DisplayName("Server chat carries the sender and message")
        public void testServerChat() {
            InputBuffer payload = roundTrip(new ChatPacket(5, "Hi"), Packets.CHAT);

            Assertions.assertEquals(5, payload.readInt());
            Assertions.assertEquals("Hi", payload.readString());
            Assertions.assertEquals(0, payload.size());
        }
    }

    @Nested
    @DisplayName("Data Tests")
    class DataTests {

        @Test
        @DisplayName("Data carries the session id and the payload byte for byte")
        public void testData() {
            byte[] bytes = { 0, 1, -1, 127, -128 };
            InputBuffer payload = roundTrip(new DataPacket(NetworkConstants.BROADCAST, bytes), Packets.DATA);

            Assertions.assertEquals(NetworkConstants.BROADCAST, payload.readInt());
            Assertions.assertArrayEquals(bytes, payload.readRemainingBytes());
        }

        @Test
        @DisplayName("Data with an empty payload carries only the session id")
        public void testEmptyData() {
            InputBuffer payload = roundTrip(new DataPacket(9, new byte[0]), Packets.DATA);

            Assertions.assertEquals(9, payload.readInt());
            Assertions.assertEquals(0, payload.size());
        }
    }

    @Nested
    @DisplayName("Time Tests")
    class TimeTests {

        @Test
        @DisplayName("A clock request carries the client's time")
        public void testClientTime() {
            InputBuffer payload = roundTrip(new TimePacket(Long.MAX_VALUE - 7), Packets.TIME);

            Assertions.assertEquals(Long.MAX_VALUE - 7, payload.readLong());
            Assertions.assertEquals(0, payload.size());
        }

        @Test
        @DisplayName("A clock answer carries the echoed time and the server's")
        public void testServerTime() {
            InputBuffer payload = roundTrip(new TimePacket(123_456_789_012L, 42L), Packets.TIME);

            Assertions.assertEquals(123_456_789_012L, payload.readLong());
            Assertions.assertEquals(42L, payload.readLong());
            Assertions.assertEquals(0, payload.size());
        }
    }

    @Nested
    @DisplayName("Udp Tests")
    class UdpTests {

        @Test
        @DisplayName("A UDP offer carries the token, the port, the feature bits and the resume token")
        public void testUdpOffer() {
            InputBuffer payload = roundTrip(new UdpPacket(-0x1234_5678_9ABC_DEF0L, 7770, 1, 42L), Packets.UDP);

            Assertions.assertEquals(-0x1234_5678_9ABC_DEF0L, payload.readLong());
            Assertions.assertEquals(7770, payload.readInt());
            Assertions.assertEquals(1, payload.readUnsignedByte());
            Assertions.assertEquals(42L, payload.readLong());
            Assertions.assertEquals(0, payload.size());
        }
    }

    @Nested
    @DisplayName("Datagram Tests")
    class DatagramTests {

        @Test
        @DisplayName("A bind carries the session id, the token and the kind only")
        public void testBind() {
            InputBuffer payload = new InputBuffer(new OutgoingDatagram(3, Long.MIN_VALUE, Datagrams.BIND).toByteArray());

            Assertions.assertEquals(3, payload.readInt());
            Assertions.assertEquals(Long.MIN_VALUE, payload.readLong());
            Assertions.assertEquals(Datagrams.BIND, Datagrams.get(payload.readUnsignedByte()));
            Assertions.assertEquals(0, payload.size());
        }

        @Test
        @DisplayName("Client state carries the header, the target and the bytes")
        public void testClientState() {
            byte[] bytes = { 0, 1, -1, 127, -128 };
            InputBuffer payload = new InputBuffer(new OutgoingDatagram(3, 99L, NetworkConstants.BROADCAST, bytes).toByteArray());

            Assertions.assertEquals(3, payload.readInt());
            Assertions.assertEquals(99L, payload.readLong());
            Assertions.assertEquals(Datagrams.STATE, Datagrams.get(payload.readUnsignedByte()));
            Assertions.assertEquals(NetworkConstants.BROADCAST, payload.readInt());
            Assertions.assertArrayEquals(bytes, payload.readRemainingBytes());
        }

        @Test
        @DisplayName("Server state carries the kind, the sender and the bytes")
        public void testServerState() {
            byte[] bytes = { 4, 5 };
            InputBuffer payload = new InputBuffer(new OutgoingDatagram(8, bytes).toByteArray());

            Assertions.assertEquals(Datagrams.STATE, Datagrams.get(payload.readUnsignedByte()));
            Assertions.assertEquals(8, payload.readInt());
            Assertions.assertArrayEquals(bytes, payload.readRemainingBytes());
        }

        @Test
        @DisplayName("Kinds past the last resolve to nothing")
        public void testUnknownKind() {
            Assertions.assertNull(Datagrams.get(Datagrams.values().length));
            Assertions.assertNull(Datagrams.get(-1));
        }
    }

    @Nested
    @DisplayName("Error Tests")
    class ErrorTests {

        @Test
        @DisplayName("Every error reason survives the round trip")
        public void testErrors() {
            for (Opcodes.Error reason : Opcodes.Error.values()) {
                InputBuffer payload = roundTrip(new ErrorPacket(reason), Packets.ERROR);

                Assertions.assertEquals(reason, Opcodes.Error.get(payload.readUnsignedByte()));
                Assertions.assertEquals(0, payload.size());
            }
        }
    }

    @Nested
    @DisplayName("Framing Tests")
    class FramingTests {

        @Test
        @DisplayName("A frame split across reads decodes once complete")
        public void testSplitFrame() {
            EmbeddedChannel channel = createChannel();
            byte[] packet = new HelloPacket(1).toByteArray();

            ByteBuf frame = Unpooled.buffer();

            frame.writeInt(packet.length);
            frame.writeBytes(packet);

            Assertions.assertFalse(channel.writeInbound(frame.readRetainedSlice(3)));
            Assertions.assertTrue(channel.writeInbound(frame.readRetainedSlice(frame.readableBytes())));

            ByteBuffer buffer = channel.readInbound();

            Assertions.assertArrayEquals(packet, buffer.array());

            frame.release();
        }

        @Test
        @DisplayName("Ids past the last packet resolve to nothing")
        public void testUnknownId() {
            Assertions.assertNull(Packets.getFromByte(Packets.values().length));
            Assertions.assertNull(Opcodes.Party.get(255));
            Assertions.assertNull(Opcodes.Error.get(-1));
            Assertions.assertNull(Opcodes.Hub.get(Opcodes.Hub.values().length));
            Assertions.assertNull(Opcodes.Account.get(-1));
        }
    }

    @Nested
    @DisplayName("Hub Tests")
    class HubTests {

        @Test
        @DisplayName("The hub's packets keep their numbers after the UI claim")
        public void testOrdinals() {
            Assertions.assertEquals(10, Packets.UI.ordinal());
            Assertions.assertEquals(11, Packets.HUB.ordinal());
            Assertions.assertEquals(12, Packets.SERVERS.ordinal());
            Assertions.assertEquals(13, Packets.ACCOUNT.ordinal());
            Assertions.assertEquals(14, Packets.STATS.ordinal());
            Assertions.assertEquals(5, Opcodes.Hub.RESULT.ordinal());
            Assertions.assertEquals(13, Opcodes.Error.NOT_LOGGED_IN.ordinal());
            Assertions.assertEquals(7, Opcodes.Error.REGION_KEY.ordinal());
            Assertions.assertEquals(12, Opcodes.Error.TRY_LATER.ordinal());
        }

        @Test
        @DisplayName("A registration ends with the server's own name")
        public void testRegister() {
            InputBuffer payload = roundTrip(new RegisterPacket("key", "Europe", "", 7770, 3, "Box"), Packets.REGISTER);

            Assertions.assertEquals("key", payload.readString());
            Assertions.assertEquals("Europe", payload.readString());
            Assertions.assertEquals("", payload.readString());
            Assertions.assertEquals(7770, payload.readInt());
            Assertions.assertEquals(3, payload.readInt());
            Assertions.assertEquals("Box", payload.readString());
            Assertions.assertEquals(0, payload.size());
        }

        @Test
        @DisplayName("Status carries the players and parties after its opcode")
        public void testStatus() {
            InputBuffer payload = roundTrip(new HubPacket(5, 2), Packets.HUB);

            Assertions.assertEquals(Opcodes.Hub.STATUS, Opcodes.Hub.get(payload.readUnsignedByte()));
            Assertions.assertEquals(5, payload.readInt());
            Assertions.assertEquals(2, payload.readInt());
            Assertions.assertEquals(0, payload.size());
        }

        @Test
        @DisplayName("Removed carries the server's id")
        public void testRemoved() {
            InputBuffer payload = roundTrip(new ServersPacket(9), Packets.SERVERS);

            Assertions.assertEquals(Opcodes.Servers.REMOVED, Opcodes.Servers.get(payload.readUnsignedByte()));
            Assertions.assertEquals(9, payload.readInt());
        }

        @Test
        @DisplayName("Logged in carries the account, its token and whether it is new")
        public void testLoggedIn() {
            InputBuffer payload = roundTrip(new AccountPacket(7L, "Ratchet", "abc", true), Packets.ACCOUNT);

            Assertions.assertEquals(Opcodes.Account.LOGGED_IN, Opcodes.Account.get(payload.readUnsignedByte()));
            Assertions.assertEquals(7L, payload.readLong());
            Assertions.assertEquals("Ratchet", payload.readString());
            Assertions.assertEquals("abc", payload.readString());
            Assertions.assertEquals(1, payload.readUnsignedByte());
        }

        @Test
        @DisplayName("A game result survives the round trip, players included")
        public void testResult() {
            GameResult.Player ratchet = new GameResult.Player(7L, "Ratchet", 0, 12, 3, 1200, true);
            GameResult.Player guest = new GameResult.Player(0L, "Guest", 1, 3, 12, 300, false);
            GameResult result = new GameResult("rac3-pal-1", "Siege", 2, 41, 600, 0, List.of(ratchet, guest));

            InputBuffer payload = roundTrip(new HubPacket(Opcodes.Hub.RESULT, result.serialize()), Packets.HUB);

            Assertions.assertEquals(Opcodes.Hub.RESULT, Opcodes.Hub.get(payload.readUnsignedByte()));
            Assertions.assertEquals(result, GameResult.read(payload, 8));
            Assertions.assertEquals(0, payload.size());
        }
    }
}
