package com.openrac.server;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.TestKeys;
import com.openrac.hub.accounts.AccountController;
import com.openrac.hub.accounts.MemoryAccountStore;
import com.openrac.hub.accounts.identity.Change;
import com.openrac.hub.net.HubChannelInitializer;
import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;
import com.openrac.identity.ServerKeys;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.out.AccountPacket;
import com.openrac.net.packets.out.HelloPacket;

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
        AccountController.loadKeys();
        List<String> records = new String(getClass().getResourceAsStream("/public-records.txt").readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        Change start = Change.read(records.getFirst());

        root = start.root();
        device = TestKeys.fixture(11, start.value());
        for (String record : records.subList(0, 2)) AccountController.directory().request("apply:" + record, "", 100);

        game.send(new HelloPacket("1", "Nick", NetworkConstants.CLIENT_KEYS));
        game.readGreeting();
        Assertions.assertNotEquals(0, game.features & NetworkConstants.FEATURE_KEYS);
        hub.send(new HelloPacket("1", "Nick", NetworkConstants.CLIENT_KEYS));
        hub.receive(Packets.HELLO);
        hub.receive(Packets.UDP);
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
