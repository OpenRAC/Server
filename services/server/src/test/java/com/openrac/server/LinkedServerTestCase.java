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
import org.junit.jupiter.api.io.TempDir;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.RegionsPacket;
import com.openrac.common.net.tls.ServerTls;
import com.openrac.hub.Engine;
import com.openrac.hub.controllers.AccountController;
import com.openrac.hub.database.MemoryHubStorage;
import com.openrac.server.controllers.HubController;
import com.openrac.server.net.netty.GameChannelInitializer;

import java.io.IOException;
import java.io.InputStream;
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
 * as a region is.
 */

public abstract class LinkedServerTestCase {
    protected static final String FAMILY = "rac3-pal-1";
    private static final long WAIT_MILLIS = 15_000;

    private final List<SocketClient> clients = new ArrayList<>();
    private final EventLoopGroup group = new MultiThreadIoEventLoopGroup(2, NioIoHandler.newFactory());
    private Engine hub;
    protected final String legacyName = "N" + UUID.randomUUID().toString().substring(0, 8);
    private SocketFactory sockets = SocketFactory.getDefault();

    @TempDir
    Path data;

    protected int hubPort;
    protected int gamePort;
    private Channel gameChannel;

    /**
     * Starts the hub, then the game server and its link to the hub.
     * @throws InterruptedException If binding a port is interrupted.
     */

    @BeforeEach
    void start() throws InterruptedException {
        // Key hubs only authenticate existing password accounts.
        MemoryHubStorage store = new MemoryHubStorage();

        store.getAccounts().insert(legacyName, BCrypt.withDefaults().hashToString(4, "lombax".toCharArray()));
        AccountController.setStorage(store);
        hub = new Engine(ServerTls.load(data.resolve("hub")), data.resolve("names"));
        hubPort = findFreePort();
        gamePort = findFreePort();

        hub.start("127.0.0.1", hubPort);

        gameChannel = new ServerBootstrap()
                .group(group)
                .channel(NioServerSocketChannel.class)
                .childHandler(ServerTls.load(data.resolve("server")).secure(new GameChannelInitializer(), false))
                .bind("127.0.0.1", gamePort)
                .sync()
                .channel();

        HubController.start(group, "127.0.0.1:" + hubPort, ServerTls.hubClient(hub.getTls()));
    }

    /**
     * Closes the clients, the game server and the hub, and forgets wrong passwords.
     */

    @AfterEach
    void stop() {
        for (SocketClient client : clients) client.close();

        HubController.stop();
        // The loopback port may be unavailable during setup.
        if (gameChannel != null) gameChannel.close().syncUninterruptibly();
        group.shutdownGracefully(0, 1, TimeUnit.SECONDS).syncUninterruptibly();
        hub.stop();
        AccountController.sweep();
        AccountController.setStorage(new MemoryHubStorage());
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

    protected SocketClient connect(int port) {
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

    protected static InputBuffer awaitListed(SocketClient client) throws InterruptedException {
        long deadline = System.currentTimeMillis() + WAIT_MILLIS;

        // The hub lists the server once its link has registered.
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
     * Connects over TLS from now on, trusting only the certificates of these two listeners.
     * @throws Exception When a certificate cannot be read.
     */

    protected void trustListeners() throws Exception {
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
}
