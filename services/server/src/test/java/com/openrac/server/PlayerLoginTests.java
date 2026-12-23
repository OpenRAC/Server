package com.openrac.server;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.openrac.TestKeys;
import com.openrac.hub.accounts.AccountController;
import com.openrac.hub.accounts.MemoryAccountStore;
import com.openrac.hub.accounts.identity.Change;
import com.openrac.hub.net.HubChannelInitializer;
import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;
import com.openrac.identity.ServerKeys;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.out.AccountPacket;
import com.openrac.net.packets.out.HelloPacket;
import com.openrac.server.discovery.Status;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Signed logins on the same embedded pipelines used by legacy clients.
 */

@DisplayName("Player key login")
class PlayerLoginTests {
    private final Client game = new Client();
    private final Client hub = new Client(new HubChannelInitializer());
    private ServerKey device;
    private String root;

    /**
     * Loads the two public records produced by the launcher.
     */

    @BeforeEach
    void setup() throws Exception {
        ServerKeys.install(TestKeys.create());
        AccountController.setStore(new MemoryAccountStore());
        AccountController.loadKeys(ServerKeys.current());
        List<String> records = new String(getClass().getResourceAsStream("/public-records.txt").readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        Change start = Change.read(records.getFirst());

        root = start.root();
        device = TestKeys.fixture(11, start.value());
        for (String record : records.subList(0, 2)) AccountController.directory().request("apply:" + record, "", 100);

        game.send(new HelloPacket("1", "Nick", NetworkConstants.CLIENT_KEYS));
        game.readGreeting();
        Assertions.assertNotEquals(0, game.features & NetworkConstants.FEATURE_KEYS);
        hub.send(new HelloPacket("rac3-online-1", "Nick", 14, 1, "12345678", DiscRegion.PAL, 16));
        hub.receive(Packets.HELLO);
        InputBuffer offer = hub.receive(Packets.UDP);

        offer.readLong();
        offer.readInt();
        Assertions.assertEquals(NetworkConstants.FEATURE_REGIONS | NetworkConstants.FEATURE_SERVERS | NetworkConstants.FEATURE_KEYS, offer.readUnsignedByte());
    }

    /**
     * Releases global test configuration.
     */

    @AfterEach
    void close() {
        game.channel.close();
        hub.channel.close();
        ServerKeys.install(null);
        AccountController.setStore(new MemoryAccountStore());
    }

    /**
     * @param client Connection asking to sign in.
     * @return Its signed server challenge.
     */

    private String challenge(Client client) {
        client.send(new AccountPacket(Opcodes.Account.BEGIN));
        InputBuffer reply = client.receive(Packets.ACCOUNT);

        Assertions.assertEquals(Opcodes.Account.CHALLENGE, Opcodes.Account.get(reply.readUnsignedByte()));
        String value = reply.readString();
        int split = value.lastIndexOf(':');

        Assertions.assertTrue(PlayerKeys.verify(ServerKeys.current().publicKey(), value.substring(0, split), value.substring(split + 1)));
        return value;
    }

    @Nested
    @DisplayName("Hellos")
    class HelloTests {

        @Test
        @DisplayName("The two-disc HELLO keeps party capabilities alongside the key challenge")
        void testHello() {
            int flags = NetworkConstants.CLIENT_KEYS | NetworkConstants.CLIENT_KEEPS_ALIVE | NetworkConstants.CLIENT_SLOTS;

            Assertions.assertEquals(14, flags);
            Assertions.assertEquals(Opcodes.Error.MATCH_STARTED, Opcodes.Error.get(14));
            Assertions.assertEquals(Opcodes.Error.INCOMPATIBLE, Opcodes.Error.get(15));
            Assertions.assertEquals(Opcodes.Error.ALREADY_PLAYING, Opcodes.Error.get(16));
            for (DiscRegion region : List.of(DiscRegion.PAL, DiscRegion.NTSC_U)) {
                Client player = new Client();
                // Each disc shows its own widest room.
                int width = region == DiscRegion.PAL ? 16 : 8;

                try {
                    player.send(new HelloPacket("rac3-online-1", "Nick", flags, 1, "12345678", region, width));
                    player.readGreeting();
                    Session session = SessionRegistry.get(player.id);

                    Assertions.assertEquals(Constants.FEATURES | NetworkConstants.FEATURE_KEYS, player.features);
                    Assertions.assertEquals(1, session.getProtocol());
                    Assertions.assertEquals("12345678", session.getBuild());
                    Assertions.assertEquals(region, session.getRegion());
                    Assertions.assertEquals(width, session.getWidth());
                    Assertions.assertTrue(session.canReadSlots());
                    Assertions.assertTrue(session.hasKeepAlive());
                    Assertions.assertFalse(session.resumes());
                    Assertions.assertTrue(challenge(player).startsWith("openrac-challenge-v1:GAME:"));
                } finally {
                    player.channel.close();
                }
            }
        }

        @ParameterizedTest
        @CsvSource({
                // HELLO flags, extensions, voice deadline, final offer byte
                "255, 8191,  false, 123",
                "255, 16383, true,  123",
                "255, 24575, false, 251",
                "255, 32767, true,  251",
                "247, 32767, true,  251"
        })
        @DisplayName("Voice deadlines and personalized Quick Match negotiate independently with or without key login")
        void gameExtensions(int flags, int mask, boolean voice, int offer) {
            Client player = new Client();
            try {
                HelloPacket hello = new HelloPacket("1", "Player", flags, 1, "12345678", DiscRegion.PAL, 8);
                hello.writeString("none");
                hello.writeInt(mask);
                player.send(hello);
                player.receive(Packets.HELLO);
                if (voice) {
                    InputBuffer state = player.receive(Packets.GAME_ADMIN);
                    Assertions.assertEquals(11, state.readUnsignedByte());
                    Assertions.assertEquals(0, state.readInt());
                    Assertions.assertEquals(0, state.size());
                }

                InputBuffer udp = player.receive(Packets.UDP);
                udp.readLong();
                udp.readInt();
                udp.readUnsignedByte();
                udp.readLong();
                Assertions.assertEquals(Status.settings().policy(), udp.readString());
                Assertions.assertEquals(offer, udp.readUnsignedByte());
                Assertions.assertEquals(0, udp.size());
                player.assertSilent();
            } finally {
                player.channel.finishAndReleaseAll();
            }
        }

        @ParameterizedTest
        @CsvSource({
                // flags, game extensions, policy, chat, authenticated datagram grant
                "254, 1151, true, true,  7",
                "254, 1087, true, true,  7",
                "254, 48, true,  true,  0",
                "254, 31, true,  true,  7",
                "254, 15, true,  true,  7",
                "222,  3, false, true,  3",
                "190,  7, true,  false, 5",
                "254,  8, true,  true,  0",
                "126,  0, true,  true,  0"
        })
        @DisplayName("An extended HELLO waits for authentication, and PING never enters the datagram grant")
        void testExtendedHello(int flags, int mask, boolean policy, boolean chat, int grant) {
            Client player = new Client();
            try {
                HelloPacket hello = new HelloPacket("rac3-online-1", "Voice", flags, 1, "12345678", DiscRegion.PAL, 8);
                hello.writeString("none");
                // The extension mask follows when bit 128 is set.
                if ((flags & 128) != 0) hello.writeInt(mask);
                player.send(hello);
                InputBuffer extra = player.readGreeting();
                // The policy hash is offered only when requested.
                if (policy) Assertions.assertEquals(Status.settings().policy(), extra.readString());
                // The chat byte follows the policy hash.
                if (chat) {
                    int offer = (mask & NetworkConstants.EXT_FILTERS) == 0 ? 1 : 3;
                    // Only explicit agreement permits a longer notice.
                    if ((mask & NetworkConstants.EXT_NOTICES) != 0) offer |= NetworkConstants.OFFER_NOTICES;

                    Assertions.assertEquals(offer, extra.readUnsignedByte());
                }
                Assertions.assertEquals(0, extra.size());
                Session session = SessionRegistry.get(player.id);
                Assertions.assertEquals(mask, session.extensions());
                Assertions.assertTrue(session.checksData() && session.canReadSlots() && session.hasKeepAlive());
                Assertions.assertFalse(session.canChat());
                Assertions.assertNull(session.datagrams());
                player.assertSilent();
                challenge(player);
                AccountPacket guest = new AccountPacket(Opcodes.Account.GUEST, "Voice");
                guest.writeString("d".repeat(64));
                player.send(guest);
                Assertions.assertEquals(Opcodes.Account.LOGGED_IN, Opcodes.Account.get(player.receive(Packets.ACCOUNT).readUnsignedByte()));
                Assertions.assertEquals(chat, session.canChat());
                // A zero grant sends no datagram offer.
                if (grant == 0) {
                    Assertions.assertNull(session.datagrams());
                    player.assertSilent();
                    return;
                }
                InputBuffer offer = player.receive(Packets.SECURE_UDP);
                Assertions.assertEquals(1, offer.readUnsignedByte());
                Assertions.assertEquals(grant, offer.readInt());
                Assertions.assertEquals(player.id, offer.readInt());
                Assertions.assertEquals(Constants.PORT, offer.readInt());
                Assertions.assertEquals(68, offer.size());
                Assertions.assertEquals((grant & 4) != 0, session.datagrams().state());
                player.assertSilent();
            } finally {
                player.channel.finishAndReleaseAll();
            }
        }

        @Test
        @DisplayName("Omitting HELLO flags keeps the legacy offer and relay defaults")
        void testLegacyHello() {
            Client legacy = new Client();

            try {
                legacy.send(new HelloPacket("0.1.0", "Nick"));
                Assertions.assertEquals(0, legacy.readGreeting().size());
                Session session = SessionRegistry.get(legacy.id);

                Assertions.assertEquals(Constants.FEATURES, legacy.features);
                Assertions.assertEquals(0, session.getProtocol());
                Assertions.assertEquals(0, session.getWidth());
                Assertions.assertEquals(DiscRegion.UNKNOWN, session.getRegion());
                Assertions.assertEquals("", session.getBuild());
                Assertions.assertFalse(session.canReadSlots());
                Assertions.assertFalse(session.hasKeepAlive());
                Assertions.assertEquals(0, session.extensions());
                Assertions.assertFalse(session.canChat());
                Assertions.assertNull(session.datagrams());
                legacy.assertSilent();
                Assertions.assertEquals("Guest Nick", session.getName());
            } finally {
                legacy.channel.close();
            }
        }
    }

    @Nested
    @DisplayName("Proofs")
    class ProofTests {
        @Test
        @DisplayName("The same account signs in at both services with independent nonces")
        void testSignedLogin() {
            for (Client client : List.of(game, hub)) {
                String answer = TestKeys.answer(challenge(client), root, device, "", false);

                client.send(new AccountPacket(Opcodes.Account.PROOF, answer));
                InputBuffer result = client.receive(Packets.ACCOUNT);

                Assertions.assertEquals(Opcodes.Account.LOGGED_IN, Opcodes.Account.get(result.readUnsignedByte()));
                Assertions.assertEquals(1, result.readLong());
                Assertions.assertEquals("Nick", result.readString());
                Assertions.assertEquals("", result.readString());
                client.send(new AccountPacket(Opcodes.Account.PROOF, answer));
                Assertions.assertEquals(Opcodes.Error.SESSION_INVALID, client.receiveError());
            }

            Assertions.assertEquals(root, SessionRegistry.get(game.id).getPlayerKey());
            Assertions.assertEquals("Nick #" + root.substring(0, 4).toUpperCase(java.util.Locale.ROOT), SessionRegistry.get(game.id).getName());
            Assertions.assertEquals(1, AccountController.getAccount(hub.channel).id());
        }

        @Test
        @DisplayName("Tampering consumes the challenge and cross-service replay fails")
        void testBadSignature() {
            String answer = TestKeys.answer(challenge(game), root, device, "", false);

            challenge(hub);
            hub.send(new AccountPacket(Opcodes.Account.PROOF, answer));
            Assertions.assertEquals(Opcodes.Error.SESSION_INVALID, hub.receiveError());
            game.send(new AccountPacket(Opcodes.Account.PROOF, answer.replace(":0:", ":1:")));
            Assertions.assertEquals(Opcodes.Error.SESSION_INVALID, game.receiveError());
            game.send(new AccountPacket(Opcodes.Account.PROOF, answer));
            Assertions.assertEquals(Opcodes.Error.SESSION_INVALID, game.receiveError());
            Assertions.assertEquals(0, SessionRegistry.get(game.id).getAccountId());
        }

        @Test
        @DisplayName("The second connection needs signed consent to close the first")
        void testSingleSession() {
            Client second = new Client();

            try {
                second.hello("name");
                game.send(new AccountPacket(Opcodes.Account.PROOF, TestKeys.answer(challenge(game), root, device, "", false)));
                game.receive(Packets.ACCOUNT);
                second.send(new AccountPacket(Opcodes.Account.PROOF, TestKeys.answer(challenge(second), root, device, "", false)));
                Assertions.assertEquals(Opcodes.Error.ALREADY_PLAYING, second.receiveError());
                second.send(new AccountPacket(Opcodes.Account.PROOF, TestKeys.answer(challenge(second), root, device, "", true)));
                second.receive(Packets.ACCOUNT);
                Assertions.assertFalse(game.channel.isActive());
            } finally {
                second.channel.close();
            }
        }
    }

    @Nested
    @DisplayName("Guest identities")
    class GuestTests {
        @Test
        @DisplayName("A guest has no stats grant and cannot use a claimed label")
        void testGuest() {
            for (Client client : List.of(game, hub)) {
                challenge(client);
                AccountPacket packet = new AccountPacket(Opcodes.Account.GUEST, "Nick");

                packet.writeString("e".repeat(64));
                client.send(packet);
                InputBuffer reply = client.receive(Packets.ACCOUNT);

                Assertions.assertEquals(Opcodes.Account.LOGGED_IN, Opcodes.Account.get(reply.readUnsignedByte()));
                Assertions.assertEquals(0, reply.readLong());
                Assertions.assertEquals("Guest #EEEE", reply.readString());
            }

            Assertions.assertEquals("e".repeat(64), SessionRegistry.get(game.id).getInstallId());
            Assertions.assertNull(AccountController.getAccount(hub.channel));
        }
    }
}
