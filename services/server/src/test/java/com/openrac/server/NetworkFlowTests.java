package com.openrac.server;

import at.favre.lib.crypto.bcrypt.BCrypt;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.hub.Hub;
import com.openrac.hub.accounts.AccountController;
import com.openrac.hub.accounts.MemoryAccountStore;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.out.AccountPacket;
import com.openrac.net.packets.out.HelloPacket;
import com.openrac.net.packets.out.PartyPacket;
import com.openrac.net.packets.out.RegionsPacket;
import com.openrac.net.packets.out.ServersPacket;
import com.openrac.net.tls.ServerTls;
import com.openrac.server.hub.HubController;
import com.openrac.server.net.ServerChannelInitializer;
import com.openrac.server.party.PartyController;
import com.openrac.system.Environment;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.net.SocketFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/**
 * Runs a hub and a game server on real sockets on this machine, the game server linked to the hub
 * as a region is: registration, heartbeats, closing, and a hub login proven at the game server.
 */

@DisplayName("Network Flow")
public class NetworkFlowTests {
    private static final String FAMILY = "rac3-pal-1";
    private static final long WAIT_MILLIS = 15_000;

    private final List<SocketClient> clients = new ArrayList<>();
    private final EventLoopGroup group = new MultiThreadIoEventLoopGroup(2, NioIoHandler.newFactory());
    private Hub hub;
    private final String legacyName = "N" + UUID.randomUUID().toString().substring(0, 8);
    private SocketFactory sockets = SocketFactory.getDefault();

    @TempDir
    Path data;

    private int hubPort;
    private int gamePort;
    private Channel gameChannel;

    /**
     * Starts the hub, then the game server and its link to the hub.
     * @throws InterruptedException If binding a port is interrupted.
     */

    @BeforeEach
    public void start() throws InterruptedException {
        // Key hubs only authenticate existing password accounts.
        MemoryAccountStore store = new MemoryAccountStore();

        store.create(legacyName, BCrypt.withDefaults().hashToString(4, "lombax".toCharArray()));
        AccountController.setStore(store);
        hub = new Hub(ServerTls.load(data.resolve("hub")), data.resolve("names"));
        hubPort = findFreePort();
        gamePort = findFreePort();

        hub.start("127.0.0.1", hubPort);

        gameChannel = new ServerBootstrap()
                .group(group)
                .channel(NioServerSocketChannel.class)
                .childHandler(ServerTls.load(data.resolve("server")).secure(new ServerChannelInitializer(), false))
                .bind("127.0.0.1", gamePort)
                .sync()
                .channel();

        HubController.start(group, "127.0.0.1:" + hubPort, ServerTls.hubClient(hub.getTls()));
    }

    /**
     * Closes the clients, the game server and the hub, and forgets wrong passwords.
     */

    @AfterEach
    public void stop() {
        for (SocketClient client : clients) client.close();

        HubController.stop();
        // The loopback port may be unavailable during setup.
        if (gameChannel != null) gameChannel.close().syncUninterruptibly();
        group.shutdownGracefully(0, 1, TimeUnit.SECONDS).syncUninterruptibly();
        hub.stop();
        AccountController.sweep();
        AccountController.setStore(new MemoryAccountStore());
    }

    /**
     * @return A port nothing listens on right now.
     */

    private static int findFreePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /**
     * @param port The port to connect to.
     * @return A new connection, closed after the test.
     */

    private SocketClient connect(int port) {
        SocketClient client = new SocketClient(port, sockets);

        clients.add(client);

        return client;
    }

    /**
     * Asks the hub for its regions until one is listed.
     * @param client A client that said hello to the hub.
     * @return The REGIONS payload after its count, which is one.
     * @throws InterruptedException If the wait is interrupted.
     */

    private static InputBuffer awaitListed(SocketClient client) throws InterruptedException {
        long deadline = System.currentTimeMillis() + WAIT_MILLIS;

        while (true) {
            client.send(new RegionsPacket(FAMILY));

            InputBuffer regions = client.receive(Packets.REGIONS);
            int count = regions.readUnsignedByte();

            // The link registers on its own thread, so the list may lag.
            if (count == 1) return regions;

            Assertions.assertTrue(System.currentTimeMillis() < deadline, "The game server never registered.");
            Thread.sleep(500);
        }
    }

    /**
     * Says hello to the hub, waits for the game server's listing, then watches the server list.
     * @param watcher A new connection to the hub.
     * @return The ADDED payload of the game server, after its opcode.
     * @throws InterruptedException If the wait is interrupted.
     */

    private static InputBuffer watch(SocketClient watcher) throws InterruptedException {
        watcher.hello("Clank");
        awaitListed(watcher);
        watcher.send(new ServersPacket(FAMILY));

        InputBuffer added = watcher.receive(Packets.SERVERS);

        Assertions.assertEquals(Opcodes.Servers.ADDED, Opcodes.Servers.get(added.readUnsignedByte()));

        return added;
    }

    /**
     * Logs in to an existing legacy account at the hub.
     * @param client A client that said hello to the hub.
     * @param name The account name.
     * @param password The password.
     * @return The LOGGED_IN payload after its opcode.
     */

    private static InputBuffer login(SocketClient client, String name, String password) {
        client.send(new AccountPacket(name, password));

        InputBuffer payload = client.receive(Packets.ACCOUNT);

        Assertions.assertEquals(Opcodes.Account.LOGGED_IN, Opcodes.Account.get(payload.readUnsignedByte()));

        return payload;
    }

    @Nested
    @DisplayName("Link Tests")
    class LinkTests {

        @Test
        @DisplayName("A game server registers with the hub and is listed under its region")
        public void testRegistered() throws InterruptedException {
            SocketClient player = connect(hubPort);

            player.hello("Ratchet");

            InputBuffer regions = awaitListed(player);

            Assertions.assertEquals(Constants.REGION.name(), regions.readString());
            Assertions.assertEquals("", regions.readString());
            Assertions.assertEquals(Constants.PORT, regions.readInt());
            Assertions.assertEquals(SessionRegistry.getCount(), regions.readInt());
        }

        @Test
        @DisplayName("The heartbeat carries the game server's player count to the hub's watchers")
        public void testHeartbeat() throws InterruptedException {
            SocketClient watcher = connect(hubPort);
            InputBuffer added = watch(watcher);
            int serverId = added.readInt();

            added.readString();
            added.readString();
            added.readString();
            added.readInt();

            int players = added.readInt();

            connect(gamePort).hello("Ratchet");

            InputBuffer changed = watcher.receive(Packets.SERVERS);

            Assertions.assertEquals(Opcodes.Servers.CHANGED, Opcodes.Servers.get(changed.readUnsignedByte()));
            Assertions.assertEquals(serverId, changed.readInt());
            Assertions.assertEquals(players + 1, changed.readInt());
        }

        @Test
        @DisplayName("A closing game server leaves the hub's list at once")
        public void testClosing() throws InterruptedException {
            SocketClient watcher = connect(hubPort);
            int serverId = watch(watcher).readInt();

            HubController.stop();

            InputBuffer removed = watcher.receive(Packets.SERVERS);

            Assertions.assertEquals(Opcodes.Servers.REMOVED, Opcodes.Servers.get(removed.readUnsignedByte()));
            Assertions.assertEquals(serverId, removed.readInt());
        }
    }

    @Nested
    @DisplayName("Account Tests")
    class AccountTests {
        /**
         * Trust only the certificates generated for these two local listeners.
         */

        @BeforeEach
        void secureClients() throws Exception {
            KeyStore trust = KeyStore.getInstance(KeyStore.getDefaultType());

            trust.load(null);
            for (String service : List.of("hub", "server")) {
                try (InputStream stream = Files.newInputStream(data.resolve(service).resolve("public/cert.pem"))) {
                    trust.setCertificateEntry(service, CertificateFactory.getInstance("X.509").generateCertificate(stream));
                }
            }

            TrustManagerFactory managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());

            managers.init(trust);
            SSLContext context = SSLContext.getInstance("TLSv1.3");

            context.init(null, managers.getTrustManagers(), null);
            sockets = context.getSocketFactory();
        }

        /** Real TLS, stream framing, negotiation, guest login and the asynchronous verifier. */
        private SocketClient policyClient(String digit) {
            SocketClient client = connect(gamePort);
            HelloPacket hello = new HelloPacket("rac3-online-1", "Tester", 254, 1, "test", DiscRegion.PAL, 8);
            hello.writeString("none");
            hello.writeInt(NetworkConstants.EXT_FILTERS);
            client.send(hello);
            client.receive(Packets.HELLO);
            InputBuffer offer = client.receive(Packets.UDP);
            offer.readLong();
            offer.readInt();
            int features = offer.readUnsignedByte();
            offer.readLong();
            offer.readString();
            String channel = Environment.getString("SERVER_PASSWORD", "");
            int expected = NetworkConstants.OFFER_CHAT | NetworkConstants.OFFER_FILTERS;
            Assertions.assertEquals(channel.isEmpty() ? expected : expected | NetworkConstants.OFFER_LOCKED, offer.readUnsignedByte());
            if ((features & NetworkConstants.FEATURE_KEYS) != 0) {
                client.send(new AccountPacket(Opcodes.Account.BEGIN));
                Assertions.assertEquals(Opcodes.Account.CHALLENGE, Opcodes.Account.get(client.receive(Packets.ACCOUNT).readUnsignedByte()));
                AccountPacket guest = new AccountPacket(Opcodes.Account.GUEST, "Tester");
                guest.writeString(digit.repeat(64));
                client.send(guest);
                Assertions.assertEquals(Opcodes.Account.LOGGED_IN, Opcodes.Account.get(client.receive(Packets.ACCOUNT).readUnsignedByte()));
            }
            if (!channel.isEmpty()) {
                client.send(request(Opcodes.Party.LIST2));
                Assertions.assertEquals(Opcodes.Error.PARTY_NOT_FOUND, client.receiveError());
                authenticateChannel(client, incorrectPassword, Opcodes.Error.ROOM_PASSWORD.ordinal() + 1);
            }
            authenticateChannel(client, channel, 0);
            return client;
        }

        private void authenticateChannel(SocketClient client, String password, int result) {
            PartyPacket request = new PartyPacket(Opcodes.Party.CHANNEL2);
            request.writeUnsignedByte(NetworkConstants.POLICY_VERSION);
            request.writeString(password);
            client.send(request);
            InputBuffer answer = client.receive(Packets.PARTY);
            Assertions.assertEquals(Opcodes.Party.CHANNEL2.ordinal(), answer.readUnsignedByte());
            Assertions.assertEquals(result, answer.readUnsignedByte());
        }

        private PartyPacket request(Opcodes.Party op) {
            PartyPacket packet = new PartyPacket(op);
            packet.writeUnsignedByte(NetworkConstants.POLICY_VERSION);
            packet.writeString("rac3-60-1");
            packet.writeUnsignedByte(1);
            return packet;
        }

        @Test
        @DisplayName("Locked room accepts only the right password over tls")
        void testLockedRoomAcceptsOnlyTheRightPasswordOverTls() throws InterruptedException {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            PrintStream previous = System.out;
            try (PrintStream stream = new PrintStream(output)) {
                System.setOut(stream);
                joinWithPassword();
            } finally {
                System.setOut(previous);
            }
            String log = output.toString();
            Assertions.assertFalse(log.contains(roomPassword));
            Assertions.assertFalse(log.contains(incorrectPassword));
            Assertions.assertFalse(log.lines().filter(line -> line.contains("connection=") || line.contains("Session ")
                    || line.contains("Connection ") || line.contains("Admission drop")).anyMatch(line -> line.contains("127.0.0.1")));
        }

        private final String roomPassword = java.util.UUID.randomUUID().toString().substring(0, 24);
        private final String incorrectPassword = java.util.UUID.randomUUID().toString().substring(0, 24);

        private void joinWithPassword() throws InterruptedException {
            SocketClient host = policyClient("a"), wrong = policyClient("b"), guest = policyClient("c");
            PartyPacket create = request(Opcodes.Party.CREATE2);
            create.writeUnsignedByte(4);
            create.writeString("test");
            create.writeUnsignedByte(NetworkConstants.LIST_VOICE);
            create.writeUnsignedByte(NetworkConstants.PLATFORM_MASK);
            create.writeUnsignedByte(NetworkConstants.INPUT_MASK);
            create.writeUnsignedByte(0);
            create.writeUnsignedByte(0);
            create.writeString(roomPassword);
            host.send(create);
            InputBuffer info = host.receive(Packets.PARTY);
            Assertions.assertEquals(Opcodes.Party.INFO.ordinal(), info.readUnsignedByte());
            String code = info.readString();
            for (SocketClient peer : List.of(wrong, guest)) {
                PartyPacket join = request(Opcodes.Party.JOIN2);
                join.writeUnsignedByte(peer == wrong ? NetworkConstants.JOIN_DIRECT : NetworkConstants.JOIN_INVITE);
                join.writeString(code);
                join.writeInt(0);
                join.writeString(peer == wrong ? incorrectPassword : roomPassword);
                peer.send(join);
                if (peer == wrong) {
                    Assertions.assertEquals(Opcodes.Error.ROOM_PASSWORD, peer.receiveError());
                    continue;
                }
                InputBuffer reservation = peer.receive(Packets.PARTY);
                Assertions.assertEquals(Opcodes.Party.RESERVED.ordinal(), reservation.readUnsignedByte());
                PartyPacket confirm = new PartyPacket(Opcodes.Party.RESERVED);
                confirm.writeUnsignedByte(NetworkConstants.POLICY_VERSION);
                confirm.writeLong(reservation.readLong());
                peer.send(confirm);
                info = peer.receive(Packets.PARTY);
                Assertions.assertEquals(Opcodes.Party.INFO.ordinal(), info.readUnsignedByte());
                Assertions.assertEquals(code, info.readString());
            }
            /* Await both leaves before shutting down the event loop shared by the test clients. */
            guest.send(new PartyPacket(Opcodes.Party.LEAVE));
            host.send(new PartyPacket(Opcodes.Party.LEAVE));
            for (int i = 0; i < 200 && PartyController.exists(code); i++) Thread.sleep(10);
            Assertions.assertFalse(PartyController.exists(code));
        }

        @Test
        @DisplayName("A hub login is proven at the game server through the server's link")
        public void testToken() throws InterruptedException {
            String name = legacyName;
            SocketClient atHub = connect(hubPort);

            atHub.hello(name);
            awaitListed(atHub);

            InputBuffer loggedIn = login(atHub, name, "lombax");
            long accountId = loggedIn.readLong();

            loggedIn.readString();

            String token = loggedIn.readString();
            SocketClient atServer = connect(gamePort);

            atServer.hello(name);
            atServer.send(new AccountPacket(Opcodes.Account.TOKEN, token));

            InputBuffer proven = atServer.receive(Packets.ACCOUNT);

            Assertions.assertEquals(Opcodes.Account.LOGGED_IN, Opcodes.Account.get(proven.readUnsignedByte()));
            Assertions.assertEquals(accountId, proven.readLong());
            Assertions.assertEquals(name, proven.readString());
        }

        @Test
        @DisplayName("A token the hub never handed out is refused at the game server")
        public void testUnknownToken() throws InterruptedException {
            SocketClient atHub = connect(hubPort);

            atHub.hello("Qwark");
            awaitListed(atHub);

            SocketClient atServer = connect(gamePort);

            atServer.hello("Qwark");
            atServer.send(new AccountPacket(Opcodes.Account.TOKEN, "not-a-token"));

            Assertions.assertEquals(Opcodes.Error.SESSION_INVALID, atServer.receiveError());
        }

        @Test
        @DisplayName("An address past its wrong passwords is told to try later, even with the right one")
        public void testLoginFailures() {
            String name = legacyName;
            SocketClient owner = connect(hubPort);

            owner.hello(name);
            login(owner, name, "lombax");

            SocketClient guesser = connect(hubPort);

            guesser.hello("Nefarious");

            for (int i = 0; i < com.openrac.hub.Constants.LOGIN_FAILURES; i++) {
                guesser.send(new AccountPacket(name, "guess" + i));
                Assertions.assertEquals(Opcodes.Error.WRONG_PASSWORD, guesser.receiveError());
            }

            guesser.send(new AccountPacket(name, "lombax"));

            Assertions.assertEquals(Opcodes.Error.TRY_LATER, guesser.receiveError());
        }
    }
}
