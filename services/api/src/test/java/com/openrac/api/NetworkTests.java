package com.openrac.api;

import at.favre.lib.crypto.bcrypt.BCrypt;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.hub.accounts.AccountController;
import com.openrac.hub.accounts.MemoryAccountStore;
import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.MatchState;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.out.AccountPacket;
import com.openrac.net.packets.out.AdminPacket;
import com.openrac.net.packets.out.ChatPacket;
import com.openrac.net.packets.out.HelloPacket;
import com.openrac.net.packets.out.PartyPacket;
import com.openrac.server.Server;
import com.openrac.server.Session;
import com.openrac.server.SessionRegistry;
import com.openrac.server.hub.HubController;
import com.openrac.system.Environment;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;

/** Exercises real TLS handshakes, admission, reports, live reads and enforcement. */

@DisplayName("Full local network")
class NetworkTests {
    @TempDir(factory = ShortDirectory.class)
    Path root;

    /** Keep the host role socket below the macOS path limit. */

    static final class ShortDirectory implements org.junit.jupiter.api.io.TempDirFactory {
        /** @return An isolated directory removed by JUnit. */

        @Override
        public Path createTempDirectory(org.junit.jupiter.api.extension.AnnotatedElementContext element,
                                        org.junit.jupiter.api.extension.ExtensionContext context) throws java.io.IOException {
            return Files.createTempDirectory(Path.of("services/api/build"), "net");
        }
    }

    private int apiPort;
    private int pagePort;
    private int hubPort;
    private int gamePort;
    private String bearer = "";

    @Nested
    @DisplayName("One hub, region and admin API")
    class ServiceTests {
        @Test
        @Timeout(60)
        @DisplayName("TLS client appears live, gets kicked, then cannot reuse a banned account")
        void testNetwork() throws Exception {
            try (ServerSocket page = new ServerSocket(0); ServerSocket first = new ServerSocket(0); ServerSocket second = new ServerSocket(0); ServerSocket third = new ServerSocket(0)) {
                pagePort = page.getLocalPort();
                apiPort = first.getLocalPort();
                hubPort = second.getLocalPort();
                gamePort = third.getLocalPort();
            }
            Path directory = Path.of("").toAbsolutePath().relativize(root.toAbsolutePath());
            Environment.load(new String[]{"--mode", "all", "--admin-web-port", Integer.toString(pagePort), "--trusted-min-score", "50", "--api-port", Integer.toString(apiPort), "--hub-port", Integer.toString(hubPort),
                    "--port", Integer.toString(gamePort), "--region-report-seconds", "1", "--tls-directory", directory.toString(),
                    "--moderation-dir", directory.resolve("moderation").toString(),
                    "--names-export", directory.resolve("names").toString(), "--result-file", directory.resolve("results.mv").toString(),
                    "--database-url", "", "--tls-cert", "", "--tls-key", "", "--allow-plain", "true"});
            MemoryAccountStore accounts = new MemoryAccountStore();
            AccountController.setStore(accounts);
            String password = Factors.token().substring(0, 24);
            String hash = BCrypt.withDefaults().hashToString(4, password.toCharArray());
            accounts.create("Operator", hash);
            accounts.create("Player", hash);
            accounts.create("Staff", hash);
            accounts.create("Subject", hash);
            accounts.create("Webowner", hash);
            accounts.create("Watcher", hash);
            String credential = Factors.token();
            accounts.addSession(PlayerKeys.hash(credential), 2, Instant.now().plusSeconds(120));

            Server server = new Server();
            try {
                server.start("127.0.0.1", gamePort);
                Assertions.assertEquals("OK", AdminCli.local(new String[]{"grant", "Operator", "owner", ""}));
                Assertions.assertTrue(AdminCli.local(new String[]{"list", "", "", ""}).contains("Operator"));
                unauthorized();
                String code = https("web/login/launcher", Map.of()).get("code").getAsString();
                String reply = AccountController.directory().request("web:" + code, "", System.currentTimeMillis() / 1000,
                        java.net.InetAddress.ofLiteral("127.0.0.2"));
                Assertions.assertEquals("near", reply.split(":")[5]);
                JsonObject login = https("auth/login", Map.of("username", "Operator", "password", password));
                JsonObject session = https("auth/totp/setup", Map.of("challenge", login.get("challenge").getAsString(),
                        "code", Factors.code(ApiTests.seed(login), System.currentTimeMillis() / 30_000)));
                bearer = session.get("token").getAsString();
                Assertions.assertEquals("owner", https("auth/me", null).get("role").getAsString());
                for (String resource : List.of("clans", "recoveries", "mirrors"))
                    Assertions.assertTrue(https(resource, null).has("items"));

                try (Socket events = socket("api", apiPort); Socket player = socket("server", gamePort)) {
                    events.getOutputStream().write(("GET /v1/events/stream?chat=true HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer "
                            + bearer + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    BufferedReader stream = new BufferedReader(new InputStreamReader(events.getInputStream(), StandardCharsets.UTF_8));
                    event(stream, "READY");
                    authenticate(player, credential);
                    send(player, new PartyPacket(Opcodes.Party.CREATE));
                    Assertions.assertEquals(Opcodes.Party.INFO.ordinal(), receive(player, Packets.PARTY).readUnsignedByte());
                    JsonObject room = waitForRoom();
                    event(stream, "JOIN");
                    if (Boolean.getBoolean("browserCheck")) {
                        checkBrowser(password);
                        InputBuffer motd = receive(player, Packets.UI);
                        Assertions.assertEquals(Opcodes.Ui.NOTICE.ordinal(), motd.readUnsignedByte());
                        Assertions.assertEquals("Welcome <b>friends</b>", motd.readString());
                    }
                    Assertions.assertEquals(2, room.getAsJsonArray("members").get(0).getAsJsonObject().get("account").getAsLong());
                    Assertions.assertEquals(2, https("sessions/live", null).getAsJsonArray("items").get(0).getAsJsonObject().get("account").getAsLong());
                    String region = room.get("server").getAsString();
                    https("players/2/mute", Map.of("duration", 60));
                    // The notice acknowledgement follows policy delivery on the same link.
                    JsonObject menus = https("servers/" + region + "/ui", null);
                    Assertions.assertEquals("AVAILABLE", menus.get("state").getAsString());
                    Assertions.assertEquals("VALID", menus.getAsJsonArray("items").get(0).getAsJsonObject().get("validation").getAsString());
                    https("servers/" + region + "/notice", Map.of("kind", "INFO", "text", "Lobby notice", "action", "server:rules"));
                    InputBuffer notice = receive(player, Packets.UI);
                    Assertions.assertEquals(Opcodes.Ui.NOTICE.ordinal(), notice.readUnsignedByte());
                    Assertions.assertEquals("Lobby notice", notice.readString());
                    send(player, new ChatPacket("Muted chat"));
                    event(stream, "REFUSAL");
                    Assertions.assertEquals("CHAT_MUTED", https("fairplay/events", null).getAsJsonArray("items").get(0)
                            .getAsJsonObject().get("reason").getAsString());

                    // This entire match fits between two region reports.
                    for (MatchState state : java.util.List.of(MatchState.STARTED, MatchState.STAGING)) {
                        PartyPacket change = new PartyPacket(Opcodes.Party.STATE);
                        change.writeUnsignedByte(state.ordinal());
                        send(player, change);
                    }
                    JsonObject match = waitForMatch();
                    Assertions.assertEquals(2, match.getAsJsonArray("players").get(0).getAsJsonObject().get("account").getAsLong());
                    String id = room.get("id").getAsString();
                    Assertions.assertTrue(https("rooms/" + id + "/members/2/kick", Map.of("reason", "Network test")).get("ok").getAsBoolean());
                    event(stream, "ADMIN_ACTION");
                    Assertions.assertEquals(Opcodes.Party.KICKED.ordinal(), receive(player, Packets.PARTY).readUnsignedByte());
                    send(player, new PartyPacket(Opcodes.Party.CREATE));
                    InputBuffer secondRoom = receive(player, Packets.PARTY);
                    Assertions.assertEquals(Opcodes.Party.INFO.ordinal(), secondRoom.readUnsignedByte());
                    String address = region + "-" + secondRoom.readString();
                    gameActions(accounts, region, stream);
                    https("servers/" + region + "/drain", Map.of());
                    https("rooms/" + address + "/close", Map.of("reason", "Maintenance"));
                    Assertions.assertEquals(Opcodes.Party.END.ordinal(), receive(player, Packets.PARTY).readUnsignedByte());
                    send(player, new PartyPacket(Opcodes.Party.CREATE));
                    Assertions.assertEquals(Opcodes.Error.TRY_LATER.ordinal(), receive(player, Packets.ERROR).readUnsignedByte());
                    https("bans", Map.of("target", "account", "value", "2", "duration", 60, "reason", "Test enforcement"));
                    Assertions.assertEquals(-1, player.getInputStream().read());
                }
                try (Socket denied = socket("server", gamePort)) {
                    hello(denied);
                    send(denied, new AccountPacket(Opcodes.Account.TOKEN, credential));
                    Assertions.assertEquals(Opcodes.Error.SESSION_INVALID.ordinal(), receive(denied, Packets.ERROR).readUnsignedByte());
                }
                removeName();
            } finally {
                server.stop();
            }
        }
    }

    /** Use the operator's real authentication and signed removal exchange. */
    private void removeName() throws Exception {
        com.openrac.hub.accounts.identity.Directory hub = AccountController.directory();
        try (InputStream resource = getClass().getResourceAsStream("/public-records.txt")) {
            List<String> records = new String(resource.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
            long now = Instant.now().getEpochSecond();
            for (int i : List.of(0, 1)) hub.request("apply:" + records.get(i), "", now);
        }
        long id = hub.getLog().lookup("Nick").id();
        Admin.RemoveName request = new Admin.RemoveName(id, "Nick", "Name rule");
        Assertions.assertEquals("OK", RemoveName.execute(request));
        Assertions.assertEquals("", hub.getLog().lookup("#" + id).name());
        Assertions.assertEquals("STALE_REVISION", RemoveName.execute(request));
    }

    /** Optional acceptance run on the same ephemeral, loopback-only TLS fixture. */

    private void checkBrowser(String password) throws Exception {
        https("admins", Map.of("account", 5, "role", "owner"));
        https("admins", Map.of("account", 6, "role", "viewer"));
        Process process = new ProcessBuilder("node", "services/api/src/test/browser.cjs", Integer.toString(pagePort))
                .redirectErrorStream(true).start();
        try {
            try (java.io.OutputStream pipe = process.getOutputStream()) {
                pipe.write(password.getBytes(StandardCharsets.UTF_8));
            }
            Assertions.assertTrue(process.waitFor(25, java.util.concurrent.TimeUnit.SECONDS));
            Assertions.assertEquals(0, process.exitValue(), new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        } finally {
            process.destroyForcibly();
        }
    }

    /** Exercise the region, hub, policy distribution and API poll over real TLS connections. */
    private void gameActions(MemoryAccountStore accounts, String region, BufferedReader stream) throws Exception {
        String scope = https("servers/" + region, null).get("scope").getAsString();
        https("server-roles", Map.of("scope", scope, "account", 3, "role", "admin"));
        try (Socket staff = socket("server", gamePort); Socket subject = socket("server", gamePort)) {
            int hidden = enterLobby(staff, accounts, 3, false);
            int target = enterLobby(subject, accounts, 4, true);
            party(staff, Opcodes.Party.ROLES);
            party(staff, Opcodes.Party.ROLES);
            // Wait until the region publishes the new card and the observer joins.
            JsonObject participant = null;
            JsonObject privateCard = null;
            for (int attempt = 0; attempt < 60 && (participant == null || privateCard == null); attempt++) {
                for (com.google.gson.JsonElement row : https("sessions/live", null).getAsJsonArray("items")) {
                    JsonObject item = row.getAsJsonObject();
                    if (item.get("session").getAsInt() == target && item.has("platform")) participant = item;
                    if (item.get("session").getAsInt() == hidden && item.has("platform")) privateCard = item;
                }
                Thread.sleep(100);
            }
            Assertions.assertNotNull(privateCard);
            Assertions.assertEquals("Hidden", privateCard.get("platform").getAsString());
            Assertions.assertEquals("Hidden", privateCard.get("input").getAsString());
            Assertions.assertNotNull(participant);
            Assertions.assertEquals("Linux", participant.get("platform").getAsString());
            Assertions.assertEquals("Xbox", participant.get("input").getAsString());
            OutgoingPacket line = new OutgoingPacket(Packets.CHAT2.ordinal());
            line.writeUnsignedByte(0);
            line.writeUnsignedByte(0);
            line.writeInt(123);
            line.writeBytes("Test message".getBytes(StandardCharsets.UTF_8));
            send(subject, line);
            event(stream, "CHAT");
            Assertions.assertTrue(stream.readLine().contains("Test message"));
            InputBuffer proof = party(staff, Opcodes.Party.EVIDENCE);
            Assertions.assertEquals(target, proof.readInt());
            Assertions.assertEquals(123, proof.readInt());
            Assertions.assertEquals(target, receive(staff, Packets.CHAT2).readInt());
            // The author receives the same chat and recipient-bound receipt.
            Assertions.assertEquals(target, party(subject, Opcodes.Party.EVIDENCE).readInt());
            Assertions.assertEquals(target, receive(subject, Packets.CHAT2).readInt());
            for (Admin.Operation op : java.util.List.of(Admin.Operation.REPORT, Admin.Operation.MUTE_VOICE, Admin.Operation.MUTE_CHAT)) {
                PartyPacket action = new PartyPacket(Opcodes.Party.ACTION);
                action.writeUnsignedByte(op.ordinal());
                action.writeInt(target);
                action.writeInt(60);
                action.writeString("Conduct");
                if (op == Admin.Operation.REPORT) {
                    action.writeUnsignedByte(1);
                    action.writeBytes(proof.readRemainingBytes());
                }
                send(staff, action);
                InputBuffer receipt = party(staff, Opcodes.Party.RECEIPT);
                Assertions.assertEquals(op.ordinal(), receipt.readUnsignedByte());
                Assertions.assertEquals(1, receipt.readUnsignedByte());
                JsonArray audit = https("audit?action=" + op.name(), null).getAsJsonArray("items");
                Assertions.assertEquals(1, audit.size());
                Assertions.assertEquals("3", audit.get(0).getAsJsonObject().get("actor").getAsString());
                // The policy broadcast follows the commit receipt. Voice must leave text intact.
                if (op != Admin.Operation.REPORT) {
                    Session member = SessionRegistry.get(target);
                    boolean chat = op == Admin.Operation.MUTE_CHAT;
                    for (int i = 0; i < 200 && (!member.voiceMuted() || member.chatMuted() != chat); i++) Thread.sleep(10);
                    Assertions.assertTrue(member.voiceMuted());
                    Assertions.assertEquals(chat, member.chatMuted());
                }
            }
            JsonObject stored = https("reports", null).getAsJsonArray("items").get(0).getAsJsonObject();
            Assertions.assertEquals(4, stored.get("subject").getAsLong());
            Assertions.assertEquals(1, stored.getAsJsonArray("evidence").size());
            String record = stored.getAsJsonArray("evidence").get(0).getAsJsonObject().get("record").getAsString();
            Assertions.assertEquals("City · Session " + target + " · Test message", ChatText.describe(record));
            try (Socket modern = socket("server", gamePort)) {
                int observer = enterLobby(modern, accounts, 6, false, NetworkConstants.EXT_ADMIN | NetworkConstants.EXT_MODERATOR);
                party(modern, Opcodes.Party.ROLES);
                OutgoingPacket report = new OutgoingPacket(Packets.REPORT.ordinal(), 0);
                report.writeInt(target);
                report.writeUnsignedByte(3);
                report.writeUnsignedByte(0);
                report.writeString("Spam");
                report.writeUnsignedByte(0);
                report.writeInt(0);
                report.writeUnsignedByte(255);
                report.writeUnsignedByte(0);
                send(modern, report);
                InputBuffer reply = receive(modern, Packets.GAME_ADMIN);
                Assertions.assertEquals(0, reply.readUnsignedByte());
                Assertions.assertEquals(1, reply.readUnsignedByte());
                JsonObject submitted = https("reports", null).getAsJsonArray("items").get(0).getAsJsonObject();
                Assertions.assertEquals(observer, submitted.get("reporterSession").getAsInt());
                Assertions.assertEquals(target, submitted.get("subjectSession").getAsInt());
                Assertions.assertEquals(scope, submitted.get("scope").getAsString());
                https("reports/" + submitted.get("id").getAsString() + "/review",
                        Map.of("decision", "dismiss", "reason", "Reviewed"));
                send(modern, report);
                Assertions.assertEquals(0, receive(modern, Packets.GAME_ADMIN).readUnsignedShort());

                // The same connection sees a scoped grant, promotion and revocation.
                https("admins", Map.of("account", 6, "role", "moderator", "scopes", List.of(scope)));
                Assertions.assertEquals(71, roster(modern, observer, target, 5));
                https("admins", Map.of("account", 6, "role", "admin"));
                Assertions.assertEquals(71, roster(modern, observer, target, 3) & 71);
                https("DELETE", "admins", Map.of("account", 6));
                Assertions.assertEquals(64, roster(modern, observer, target, 0));
                https("admins", Map.of("account", 6, "role", "moderator", "expiresAt", Instant.now().plusSeconds(2).toString()));
                Assertions.assertEquals(71, roster(modern, observer, target, 5));
                Assertions.assertEquals(64, roster(modern, observer, target, 0));
            }
            trustedInvite(staff, subject);
        }
    }

    /**
     * @param host Signed-in creator.
     * @param invitee Signed-in friend joining a hidden trusted room.
     */

    private void trustedInvite(Socket host, Socket invitee) throws Exception {
        // Allow a heartbeat and score refresh to cross both TLS links.
        for (int attempt = 0; attempt < 100 && !(HubController.trusted(3) && HubController.trusted(4)); attempt++) Thread.sleep(100);

        Assertions.assertTrue(HubController.trusted(3));
        Assertions.assertTrue(HubController.trusted(4));
        Assertions.assertFalse(HubController.trusted(0));
        PartyPacket create = admission(Opcodes.Party.CREATE2);
        create.writeUnsignedByte(4);
        create.writeString("Friends");
        create.writeUnsignedByte(NetworkConstants.LIST_HIDDEN | NetworkConstants.LIST_TRUSTED);
        create.writeUnsignedByte(NetworkConstants.PLATFORM_MASK);
        create.writeUnsignedByte(NetworkConstants.INPUT_MASK);
        create.writeUnsignedByte(0);
        create.writeUnsignedByte(0);
        create.writeString("");
        send(host, create);
        String code = party(host, Opcodes.Party.INFO).readString();

        PartyPacket join = admission(Opcodes.Party.JOIN2);
        join.writeUnsignedByte(NetworkConstants.JOIN_INVITE);
        join.writeString(code);
        join.writeInt(0);
        join.writeString("");
        send(invitee, join);
        PartyPacket confirm = new PartyPacket(Opcodes.Party.RESERVED);
        confirm.writeUnsignedByte(NetworkConstants.POLICY_VERSION);
        confirm.writeLong(party(invitee, Opcodes.Party.RESERVED).readLong());
        send(invitee, confirm);
        Assertions.assertEquals(code, party(invitee, Opcodes.Party.INFO).readString());
    }

    /**
     * @param operation Room request.
     * @return The fixed single-player admission header.
     */

    private PartyPacket admission(Opcodes.Party operation) {
        PartyPacket packet = new PartyPacket(operation);
        packet.writeUnsignedByte(NetworkConstants.POLICY_VERSION);
        packet.writeString("rac3-60-1");
        packet.writeUnsignedByte(1);
        return packet;
    }

    private int enterLobby(Socket socket, MemoryAccountStore accounts, long account, boolean visible) throws Exception {
        return enterLobby(socket, accounts, account, visible, 0);
    }

    private int enterLobby(Socket socket, MemoryAccountStore accounts, long account, boolean visible, int extensions) throws Exception {
        String token = Factors.token();
        accounts.addSession(PlayerKeys.hash(token), account, Instant.now().plusSeconds(60));
        HelloPacket hello = new HelloPacket("1", "Player", NetworkConstants.CLIENT_CHAT | NetworkConstants.CLIENT_EXTENDED, 1, "build", DiscRegion.PAL, 8);
        hello.writeString("none");
        hello.writeInt(NetworkConstants.EXT_FILTERS | extensions);
        send(socket, hello);
        int id = receive(socket, Packets.HELLO).readInt();
        receive(socket, Packets.UDP);
        send(socket, new AccountPacket(Opcodes.Account.TOKEN, token));
        Assertions.assertEquals(Opcodes.Account.LOGGED_IN.ordinal(), receive(socket, Packets.ACCOUNT).readUnsignedByte());
        OutgoingPacket card = new OutgoingPacket(Packets.CARD.ordinal());
        card.writeUnsignedByte(1);
        card.writeString("");
        card.writeUnsignedByte(0);
        card.writeString("1");
        card.writeString("build");
        card.writeUnsignedByte(0);
        card.writeString("none");
        card.writeUnsignedByte(visible ? 1 : 0);
        send(socket, card);
        receive(socket, Packets.ROSTER);
        return id;
    }

    /** Read the badge and permissions from one extended replacement roster. */

    private int roster(Socket socket, int self, int target, int role) throws Exception {
        // A previous report can still have an outstanding roster.
        for (int attempt = 0; attempt < 10; attempt++) {
            InputBuffer frame = party(socket, Opcodes.Party.ROLES);
            int count = frame.readUnsignedByte();
            int mask = -1;
            int badge = -1;
            for (int i = 0; i < count; i++) {
                int id = frame.readInt();
                int powers = frame.readUnsignedShort();
                frame.readString();
                int rank = frame.readUnsignedByte();
                if (id == self) badge = rank;
                if (id == target) mask = powers;
            }
            frame.readString();
            frame.readUnsignedByte();
            Assertions.assertEquals(0, frame.size());
            if (badge == role) return mask;
        }
        throw new AssertionError("Missing live role " + role);
    }

    /** Policy updates can replace the roster before a decision reaches the sender. */
    private InputBuffer party(Socket socket, Opcodes.Party expected) throws Exception {
        DataInputStream input = new DataInputStream(socket.getInputStream());
        for (int i = 0; i < 20; ++i) {
            InputBuffer frame = new InputBuffer(input.readNBytes(input.readInt()));
            int packet = frame.readUnsignedByte();
            if (packet == Packets.ROSTER.ordinal()) continue;
            Assertions.assertEquals(Packets.PARTY.ordinal(), packet);
            Opcodes.Party op = Opcodes.Party.get(frame.readUnsignedByte());
            if (op == expected) return frame;
            Assertions.assertEquals(Opcodes.Party.ROLES, op);
        }
        throw new AssertionError("Missing party packet " + expected);
    }

    /**
     * Wait through unrelated events and HTTP chunk framing.
     * @param stream Open event stream.
     * @param name Expected event type.
     */

    private void event(BufferedReader stream, String name) throws Exception {
        for (int lines = 0; lines < 256; lines++) {
            String line = stream.readLine();
            if (line == null) break;
            if (line.equals("event: " + name)) return;
        }
        throw new AssertionError("Missing stream event " + name);
    }

    /** @return The first room visible after the region heartbeat. */

    private JsonObject waitForRoom() throws Exception {
        for (int attempt = 0; attempt < 60; attempt++) {
            if (https("health", null).get("hub").getAsString().equals("UP")) {
                JsonArray rooms = https("rooms", null).getAsJsonArray("items");
                if (!rooms.isEmpty()) return rooms.get(0).getAsJsonObject();
            }
            Thread.sleep(200);
        }
        throw new AssertionError("No region report reached the API.");
    }

    /** @return The completed short match after ingestion. */

    private JsonObject waitForMatch() throws Exception {
        for (int attempt = 0; attempt < 60; attempt++) {
            JsonArray matches = https("matches", null).getAsJsonArray("items");
            if (!matches.isEmpty()) return matches.get(0).getAsJsonObject();

            Thread.sleep(200);
        }
        throw new AssertionError("Match completion did not reach history.");
    }

    /** Exercise plaintext, unknown identities and non-hub action senders. */

    private void unauthorized() throws Exception {
        try (Socket plain = new Socket("127.0.0.1", hubPort)) {
            plain.setSoTimeout(3000);
            send(plain, new AdminPacket(Admin.Op.BEGIN));
            Assertions.assertEquals(-1, plain.getInputStream().read());
        }
        try (Socket link = socket("hub", hubPort)) {
            send(link, new AdminPacket(Admin.Op.BEGIN));
            InputBuffer challenge = receive(link, Packets.ADMIN);
            Assertions.assertEquals(Admin.Op.CHALLENGE, AdminPacket.opcode(challenge));
            ServerKey unknown = new ServerKey.Jdk(KeyPairGenerator.getInstance("Ed25519").generateKeyPair());
            String proof = unknown.sign((Admin.DOMAIN + challenge.readString()).getBytes(StandardCharsets.UTF_8));
            send(link, new AdminPacket(Admin.Op.PROOF, unknown.publicKey(), proof));
            Assertions.assertEquals(-1, link.getInputStream().read());
        }
        try (Socket player = socket("server", gamePort)) {
            hello(player);
            send(player, new AdminPacket(Admin.Op.APPLY));
            Assertions.assertEquals(-1, player.getInputStream().read());
        }
        try (Socket plain = new Socket("127.0.0.1", apiPort)) {
            plain.setSoTimeout(3000);
            plain.getOutputStream().write("GET /v1/health HTTP/1.1\r\nHost: localhost\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            Assertions.assertTrue(new String(plain.getInputStream().readAllBytes(), StandardCharsets.US_ASCII).startsWith("HTTP/1.1 426"));
        }
    }

    /**
     * Complete the greeting and consume the UDP offer.
     * @param client Connected game client.
     */

    private void hello(Socket client) throws Exception {
        send(client, new HelloPacket("1", "Player"));
        receive(client, Packets.HELLO);
        receive(client, Packets.UDP);
    }

    /**
     * Upgrade the guest connection to a linked account.
     * @param client Connected game client.
     * @param token Generated game credential.
     */

    private void authenticate(Socket client, String token) throws Exception {
        hello(client);
        send(client, new AccountPacket(Opcodes.Account.TOKEN, token));
        Assertions.assertEquals(Opcodes.Account.LOGGED_IN.ordinal(), receive(client, Packets.ACCOUNT).readUnsignedByte());
    }

    /**
     * Send one ordinary game frame over the test connection.
     * @param socket Connected peer.
     * @param packet Packet before framing.
     */

    private void send(Socket socket, OutgoingPacket packet) throws Exception {
        DataOutputStream out = new DataOutputStream(socket.getOutputStream());
        out.writeInt(packet.size());
        out.write(packet.toByteArray());
        out.flush();
    }

    /**
     * @param socket Connected peer.
     * @param expected Expected packet id.
     * @return The remainder of a verified packet.
     */

    private InputBuffer receive(Socket socket, Packets expected) throws Exception {
        DataInputStream in = new DataInputStream(socket.getInputStream());
        InputBuffer frame = new InputBuffer(in.readNBytes(in.readInt()));
        Assertions.assertEquals(expected.ordinal(), frame.readUnsignedByte());
        return frame;
    }

    /**
     * @param service Certificate directory name.
     * @param port Ephemeral listener port.
     * @return A TLS connection pinned to the temporary service certificate.
     */

    private SSLSocket socket(String service, int port) throws Exception {
        KeyStore pins = KeyStore.getInstance(KeyStore.getDefaultType());
        pins.load(null, null);
        try (InputStream input = Files.newInputStream(root.resolve(service + "/public/cert.pem"))) {
            pins.setCertificateEntry(service, CertificateFactory.getInstance("X.509").generateCertificate(input));
        }
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(pins);
        SSLContext context = SSLContext.getInstance("TLSv1.3");
        context.init(null, trust.getTrustManagers(), null);
        SSLSocket socket = (SSLSocket) context.getSocketFactory().createSocket("127.0.0.1", port);
        socket.setSoTimeout(6000);
        socket.startHandshake();
        return socket;
    }

    /**
     * @param path Path relative to v1.
     * @param request POST fields or null for a read.
     * @return The parsed JSON returned over TLS.
     */

    private JsonObject https(String path, Object request) throws Exception {
        return https(request == null ? "GET" : "POST", path, request);
    }

    private JsonObject https(String method, String path, Object request) throws Exception {
        try (Socket socket = socket("api", apiPort)) {
            String body = request == null ? "" : Router.json.toJson(request);
            String headers = method + " /v1/" + path + " HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer " + bearer
                    + "\r\nOrigin: http://localhost:3000\r\nX-OpenRAC-Admin: 1\r\nContent-Type: application/json\r\nContent-Length: " + body.length() + "\r\n\r\n";
            socket.getOutputStream().write((headers + body).getBytes(StandardCharsets.UTF_8));
            String response = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            Assertions.assertTrue(response.startsWith("HTTP/1.1 200"), path);
            return JsonParser.parseString(response.split("\r\n\r\n", 2)[1]).getAsJsonObject();
        }
    }
}
