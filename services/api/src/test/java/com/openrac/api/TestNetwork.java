package com.openrac.api;

import at.favre.lib.crypto.bcrypt.BCrypt;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Assertions;

import com.openrac.api.utils.JsonUtils;
import com.openrac.api.utils.auth.AuthenticatorCodes;
import com.openrac.api.utils.auth.Secrets;
import com.openrac.common.system.Environment;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.controllers.AccountController;
import com.openrac.hub.database.MemoryHubStorage;
import com.openrac.server.Engine;

import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.time.Instant;
import java.util.Map;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;

/**
 * One game server with its hub and API on loopback, reached over TLS as players and staff reach them.
 */

final class TestNetwork implements AutoCloseable {
    private static final int TIMEOUT_MILLIS = 6000;
    private static final int HASH_COST = 4;
    private static final int CODE_MILLIS = 30_000;
    private static final int SESSION_SECONDS = 120;
    private final LoopbackPorts ports = LoopbackPorts.find();
    private final String password = Secrets.createToken().substring(0, 24);
    private final String passwordHash = BCrypt.withDefaults().hashToString(HASH_COST, password.toCharArray());
    private final Path root;
    private final MemoryHubStorage accounts;
    private final Engine server;
    private String token = ""; // The staff session, empty before the sign-in.

    /**
     * @param root An empty folder with a short path, because a Unix socket goes there.
     * @throws IOException If no port is free.
     */

    TestNetwork(Path root) throws IOException {
        this.root = root;
        Path directory = Path.of("").toAbsolutePath().relativize(root.toAbsolutePath());
        Environment.load(new String[]{"--mode", "all", "--trusted-min-score", "50", "--api-port", "" + ports.api(), "--hub-port", "" + ports.hub(),
                "--port", "" + ports.game(), "--region-report-seconds", "1", "--tls-directory", directory.toString(),
                "--moderation-dir", directory.resolve("moderation").toString(), "--names-export", directory.resolve("names").toString(),
                "--result-file", directory.resolve("results.mv").toString(), "--database-url", "", "--tls-cert", "", "--tls-key", "",
                "--allow-plain", "true"});
        // Constants keep the settings of the moment they are first read.
        accounts = new MemoryHubStorage();
        AccountController.setStorage(accounts);
        server = new Engine();
    }

    /**
     * Opens every port.
     * @throws Exception If one of them is taken.
     */

    void start() throws Exception {
        server.start(LoopbackPorts.HOST, ports.game());
    }

    /**
     * Stops the server with its hub and API.
     */

    @Override
    public void close() {
        server.stop();
    }

    /**
     * Registers players, numbered from one.
     * @param names Their names.
     */

    void register(String... names) {
        for (String name : names) accounts.getAccounts().insert(name, passwordHash);
    }

    /**
     * @param account A player.
     * @return A new session for its game.
     */

    String createSession(long account) {
        String session = Secrets.createToken();
        accounts.getSessions().insert(PlayerKeys.hash(session), account, Instant.now().plusSeconds(SESSION_SECONDS));
        return session;
    }

    /**
     * Signs an owner in to the API for the first time. Later requests carry the session.
     * @param name The owner's name.
     * @throws Exception If the API cannot be reached.
     */

    void enroll(String name) throws Exception {
        JsonObject login = post("auth/login", Map.of("username", name, "password", password));
        String code = AuthenticatorCodes.create(TestApi.readSeed(login), System.currentTimeMillis() / CODE_MILLIS);
        token = post("auth/totp/setup", Map.of("challenge", login.get("challenge").getAsString(), "code", code)).get("token").getAsString();
    }

    /**
     * @return A game connected to the server.
     * @throws Exception If the server cannot be reached.
     */

    GameClient openGame() throws Exception {
        return new GameClient(connect("server", ports.game()));
    }

    /**
     * @return A connection to the hub from a machine it does not know.
     * @throws Exception If the hub cannot be reached.
     */

    GameClient openHubLink() throws Exception {
        return new GameClient(connect("hub", ports.hub()));
    }

    /**
     * @return A connection to the hub without TLS.
     * @throws IOException If the hub cannot be reached.
     */

    GameClient openPlainHubLink() throws IOException {
        return new GameClient(connectPlain(ports.hub()));
    }

    /**
     * @return A connection to the API without TLS.
     * @throws IOException If the API cannot be reached.
     */

    Socket openPlainApi() throws IOException {
        return connectPlain(ports.api());
    }

    /**
     * @return The signed-in operator's event stream.
     * @throws Exception If the API cannot be reached.
     */

    EventReader openEvents() throws Exception {
        return new EventReader(connect("api", ports.api()), token);
    }

    /**
     * @param path The path under /v1.
     * @return The answer, which must be a success.
     * @throws Exception If the API cannot be reached.
     */

    JsonObject get(String path) throws Exception {
        return request("GET", path, null);
    }

    /**
     * @param path The path under /v1.
     * @param body The JSON body.
     * @return The answer, which must be a success.
     * @throws Exception If the API cannot be reached.
     */

    JsonObject post(String path, Object body) throws Exception {
        return request("POST", path, body);
    }

    /**
     * @param method The verb.
     * @param path The path under /v1.
     * @param body The JSON body, or null for none.
     * @return The answer, which must be a success.
     * @throws Exception If the API cannot be reached.
     */

    JsonObject request(String method, String path, Object body) throws Exception {
        try (Socket socket = connect("api", ports.api())) {
            String content = body == null ? "" : JsonUtils.toJson(body);
            String headers = method + " /v1/" + path + " HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer " + token
                    + "\r\nOrigin: http://localhost:3000\r\nX-OpenRAC-Admin: 1\r\nContent-Type: application/json\r\nContent-Length: " + content.length()
                    + "\r\n\r\n";
            socket.getOutputStream().write((headers + content).getBytes(StandardCharsets.UTF_8));
            String response = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            Assertions.assertTrue(response.startsWith("HTTP/1.1 200"), path);
            return JsonParser.parseString(response.split("\r\n\r\n", 2)[1]).getAsJsonObject();
        }
    }

    /**
     * @param port A service's port.
     * @return A connection to it without TLS.
     * @throws IOException If the service cannot be reached.
     */

    private static Socket connectPlain(int port) throws IOException {
        Socket socket = new Socket(LoopbackPorts.HOST, port);
        socket.setSoTimeout(TIMEOUT_MILLIS);
        return socket;
    }

    /**
     * @param service The service's folder of certificates.
     * @param port Its port.
     * @return A TLS connection that trusts only that service.
     * @throws IOException If the service cannot be reached.
     * @throws GeneralSecurityException If its certificate cannot be read.
     */

    private SSLSocket connect(String service, int port) throws IOException, GeneralSecurityException {
        KeyStore pins = KeyStore.getInstance(KeyStore.getDefaultType());
        pins.load(null, null);
        try (InputStream file = Files.newInputStream(root.resolve(service + "/public/cert.pem"))) {
            pins.setCertificateEntry(service, CertificateFactory.getInstance("X.509").generateCertificate(file));
        }

        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(pins);
        SSLContext context = SSLContext.getInstance("TLSv1.3");
        context.init(null, trust.getTrustManagers(), null);
        SSLSocket socket = (SSLSocket) context.getSocketFactory().createSocket(LoopbackPorts.HOST, port);
        socket.setSoTimeout(TIMEOUT_MILLIS);
        socket.startHandshake();
        return socket;
    }
}
