package com.openrac.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.AnnotatedElementContext;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.io.TempDirFactory;

import com.openrac.api.tools.LocalRoles;
import com.openrac.api.tools.RemoveName;
import com.openrac.api.utils.ChatText;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.admin.AdminOpcode;
import com.openrac.common.net.packets.model.moderation.GameOperation;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.model.players.NameRemoval;
import com.openrac.common.net.packets.out.AccountPacket;
import com.openrac.common.net.packets.out.AdminPacket;
import com.openrac.common.net.packets.out.ChatPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.controllers.DirectoryController;
import com.openrac.hub.directory.Directory;
import com.openrac.server.controllers.HubController;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.hub.HubTrust;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * Follows players and staff through a whole network over real TLS connections: a game server, its hub
 * and the API. The steps build on each other, because the services keep their ports for the whole process.
 */

@DisplayName("Full local network")
class NetworkTests {
    private static final long PLAYER = 2;
    private static final long STAFF = 3;
    private static final long SUBJECT = 4;
    private static final long WATCHER = 6;
    private static final int POWERS = 71; // The roster's bits for reporting, kicking and both mutes.
    private static final int REPORTING = 64; // The roster's bit for reporting alone.
    private static final int MODERATOR_BADGE = 5;
    private static final int ADMIN_BADGE = 3;
    private static final int PLAYER_BADGE = 0;

    /** Holds the host's role socket, so its path has to stay below macOS's limit. */

    @TempDir(factory = ShortDirectory.class)
    Path root;
    private TestNetwork network;
    private String region;

    @Test
    @Timeout(60)
    @DisplayName("TLS client appears live, gets kicked, then cannot reuse a banned account")
    void testNetwork() throws Exception {
        try (TestNetwork running = new TestNetwork(root)) {
            network = running;
            network.register("Operator", "Player", "Staff", "Subject", "Webowner", "Watcher");
            String session = network.createSession(PLAYER);
            leaveSocket();
            network.start();

            checkHostCommand();
            checkStrangers();
            checkLauncherSignIn();
            network.enroll("Operator");
            Assertions.assertEquals("owner", network.get("auth/me").get("role").getAsString());
            for (String resource : List.of("clans", "recoveries", "mirrors")) Assertions.assertTrue(network.get(resource).has("items"));

            try (EventReader events = network.openEvents(); GameClient player = network.openGame()) {
                events.await("READY");
                player.signIn(session);
                JsonObject room = checkPresence(player, events);
                checkMenus();
                checkMute(player, events);
                checkMatch(player);
                String second = checkKick(player, events, room.get("id").getAsString());
                checkGameModeration(events);
                checkShutdown(player, second);
            }

            checkBannedSession(session);
            checkNameRemoval();
        }
    }

    /**
     * Leaves the role socket's file behind, as a killed service does.
     */

    private void leaveSocket() throws IOException {
        Path folder = Files.createDirectories(root.resolve("api").resolve("local"));
        Files.createFile(folder.resolve("roles.sock"));
    }

    /**
     * The host names the first owner through the local socket.
     */

    private void checkHostCommand() throws IOException {
        Assertions.assertEquals("OK", LocalRoles.send("grant", "Operator", "owner"));
        Assertions.assertTrue(LocalRoles.send("list").contains("Operator"));
    }

    /**
     * Neither plaintext, an unknown API nor a player gets anywhere.
     */

    private void checkStrangers() throws Exception {
        try (GameClient plain = network.openPlainHubLink()) {
            plain.send(new AdminPacket(AdminOpcode.BEGIN));
            Assertions.assertTrue(plain.isClosed());
        }

        try (GameClient link = network.openHubLink()) {
            link.send(new AdminPacket(AdminOpcode.BEGIN));
            InputBuffer challenge = link.receive(Packets.ADMIN);
            Assertions.assertEquals(AdminOpcode.CHALLENGE, AdminOpcode.read(challenge));
            ServerKey unknown = TestKeys.create();
            String proof = unknown.sign((AdminConstants.DOMAIN + challenge.readString()).getBytes(StandardCharsets.UTF_8));
            link.send(new AdminPacket(AdminOpcode.PROOF, unknown.publicKey(), proof));
            Assertions.assertTrue(link.isClosed());
        }

        try (GameClient player = network.openGame()) {
            player.greet();
            player.send(new AdminPacket(AdminOpcode.APPLY));
            Assertions.assertTrue(player.isClosed());
        }

        try (Socket plain = network.openPlainApi()) {
            plain.getOutputStream().write("GET /v1/health HTTP/1.1\r\nHost: localhost\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            String answer = new String(plain.getInputStream().readAllBytes(), StandardCharsets.US_ASCII);
            Assertions.assertTrue(answer.startsWith("HTTP/1.1 426"));
        }
    }

    /**
     * A launcher behind the browser's own address counts as near.
     */

    private void checkLauncherSignIn() throws Exception {
        String code = network.post("web/login/launcher", Map.of()).get("code").getAsString();
        String reply = DirectoryController.getDirectory().request("web:" + code, "", Instant.now().getEpochSecond(), InetAddress.ofLiteral("127.0.0.2"));
        Assertions.assertEquals("near", reply.split(":")[5]);
    }

    /**
     * A player who opens a room shows up in the API.
     * @param player The player's game.
     * @param events The staff page.
     * @return The room.
     */

    private JsonObject checkPresence(GameClient player, EventReader events) throws Exception {
        player.send(new PartyPacket(Opcodes.Party.CREATE));
        Assertions.assertEquals(Opcodes.Party.INFO.ordinal(), player.receive(Packets.PARTY).readUnsignedByte());
        JsonObject room = awaitItem("rooms");
        events.await("JOIN");
        Assertions.assertEquals(PLAYER, room.getAsJsonArray("members").get(0).getAsJsonObject().get("account").getAsLong());
        Assertions.assertEquals(PLAYER, getItem("sessions/live").get("account").getAsLong());
        region = room.get("server").getAsString();
        return room;
    }

    /**
     * Staff see which menus the server adds to the game.
     */

    private void checkMenus() throws Exception {
        JsonObject menus = network.get("servers/" + region + "/ui");
        Assertions.assertEquals("AVAILABLE", menus.get("state").getAsString());
        Assertions.assertEquals("VALID", menus.getAsJsonArray("items").get(0).getAsJsonObject().get("validation").getAsString());
    }

    /**
     * A mute silences the player at once. The notice proves it arrived, because it follows on the same link.
     * @param player The player's game.
     * @param events The staff page.
     */

    private void checkMute(GameClient player, EventReader events) throws Exception {
        network.post("players/2/mute", Map.of("duration", 60));
        network.post("servers/" + region + "/notice", Map.of("kind", "INFO", "text", "Lobby notice", "action", "server:rules"));
        InputBuffer notice = player.receive(Packets.UI);
        Assertions.assertEquals(Opcodes.Ui.NOTICE.ordinal(), notice.readUnsignedByte());
        Assertions.assertEquals("Lobby notice", notice.readString());

        player.send(new ChatPacket("Muted chat"));
        events.await("REFUSAL");
        Assertions.assertEquals("CHAT_MUTED", getItem("fairplay/events").get("reason").getAsString());
    }

    /**
     * A match that fits between two of the server's reports still reaches the history.
     * @param player The player's game.
     */

    private void checkMatch(GameClient player) throws Exception {
        for (MatchState state : List.of(MatchState.STARTED, MatchState.STAGING)) {
            PartyPacket change = new PartyPacket(Opcodes.Party.STATE);
            change.writeUnsignedByte(state.ordinal());
            player.send(change);
        }

        JsonObject match = awaitItem("matches");
        Assertions.assertEquals(PLAYER, match.getAsJsonArray("players").get(0).getAsJsonObject().get("account").getAsLong());
    }

    /**
     * Staff kick the player, who opens another room.
     * @param player The player's game.
     * @param events The staff page.
     * @param room The room the player is kicked from.
     * @return The new room.
     */

    private String checkKick(GameClient player, EventReader events, String room) throws Exception {
        Assertions.assertTrue(network.post("rooms/" + room + "/members/2/kick", Map.of("reason", "Network test")).get("ok").getAsBoolean());
        events.await("ADMIN_ACTION");
        Assertions.assertEquals(Opcodes.Party.KICKED.ordinal(), player.receive(Packets.PARTY).readUnsignedByte());

        player.send(new PartyPacket(Opcodes.Party.CREATE));
        InputBuffer second = player.receive(Packets.PARTY);
        Assertions.assertEquals(Opcodes.Party.INFO.ordinal(), second.readUnsignedByte());
        return region + "-" + second.readString();
    }

    /**
     * Players with a role on the server moderate from inside the game.
     * @param events The staff page.
     */

    private void checkGameModeration(EventReader events) throws Exception {
        String scope = network.get("servers/" + region).get("scope").getAsString();
        network.post("server-roles", Map.of("scope", scope, "account", STAFF, "role", "admin"));

        try (GameClient staff = network.openGame(); GameClient subject = network.openGame()) {
            int hidden = staff.enterLobby(network.createSession(STAFF), false, 0);
            int target = subject.enterLobby(network.createSession(SUBJECT), true, 0);
            staff.receiveParty(Opcodes.Party.ROLES);
            staff.receiveParty(Opcodes.Party.ROLES);
            checkMachines(hidden, target);

            InputBuffer proof = checkChat(staff, subject, target, events);
            for (GameOperation operation : List.of(GameOperation.REPORT, GameOperation.MUTE_VOICE, GameOperation.MUTE_CHAT))
                checkAction(staff, operation, target, proof);

            checkReport(target);
            checkQueue(scope, target);
            checkTrustedRoom(staff, subject);
        }
    }

    /**
     * Staff see the machines only of players who share them.
     * @param hidden The session of a player who does not.
     * @param shown The session of one who does.
     */

    private void checkMachines(int hidden, int shown) throws Exception {
        JsonObject secret = awaitMachine(hidden);
        Assertions.assertEquals("Hidden", secret.get("platform").getAsString());
        Assertions.assertEquals("Hidden", secret.get("input").getAsString());
        JsonObject open = awaitMachine(shown);
        Assertions.assertEquals("Linux", open.get("platform").getAsString());
        Assertions.assertEquals("Xbox", open.get("input").getAsString());
    }

    /**
     * Chat reaches the staff page and every player, each with a receipt of its own.
     * @param staff A player on the server.
     * @param author The player who writes.
     * @param session The author's session.
     * @param events The staff page.
     * @return The staff player's receipt.
     */

    private static InputBuffer checkChat(GameClient staff, GameClient author, int session, EventReader events) throws Exception {
        OutgoingPacket line = new OutgoingPacket(Packets.CHAT2.ordinal());
        line.writeUnsignedByte(0);
        line.writeUnsignedByte(0);
        line.writeInt(123);
        line.writeBytes("Test message".getBytes(StandardCharsets.UTF_8));
        author.send(line);
        Assertions.assertTrue(events.await("CHAT").contains("Test message"));

        InputBuffer receipt = staff.receiveParty(Opcodes.Party.EVIDENCE);
        Assertions.assertEquals(session, receipt.readInt());
        Assertions.assertEquals(123, receipt.readInt());
        Assertions.assertEquals(session, staff.receive(Packets.CHAT2).readInt());
        // The author receives the same chat and recipient-bound receipt.
        Assertions.assertEquals(session, author.receiveParty(Opcodes.Party.EVIDENCE).readInt());
        Assertions.assertEquals(session, author.receive(Packets.CHAT2).readInt());
        return receipt;
    }

    /**
     * An action is confirmed, audited once and takes effect.
     * @param staff The player who acts.
     * @param operation What it does.
     * @param target The other player's session.
     * @param proof The chat receipt a report carries. Only the first report can read it.
     */

    private void checkAction(GameClient staff, GameOperation operation, int target, InputBuffer proof) throws Exception {
        PartyPacket action = new PartyPacket(Opcodes.Party.ACTION);
        action.writeUnsignedByte(operation.ordinal());
        action.writeInt(target);
        action.writeInt(60);
        action.writeString("Conduct");
        if (operation == GameOperation.REPORT) {
            action.writeUnsignedByte(1);
            action.writeBytes(proof.readRemainingBytes());
        }
        staff.send(action);

        InputBuffer receipt = staff.receiveParty(Opcodes.Party.RECEIPT);
        Assertions.assertEquals(operation.ordinal(), receipt.readUnsignedByte());
        Assertions.assertEquals(1, receipt.readUnsignedByte());
        JsonArray audit = network.get("audit?action=" + operation.name()).getAsJsonArray("items");
        Assertions.assertEquals(1, audit.size());
        Assertions.assertEquals(Long.toString(STAFF), audit.get(0).getAsJsonObject().get("actor").getAsString());
        if (operation == GameOperation.REPORT) return;

        // The policy broadcast follows the receipt. Voice must leave text intact.
        Session member = SessionController.get(target);
        boolean silenced = operation == GameOperation.MUTE_CHAT;
        for (int i = 0; i < 200 && (!member.getAccess().isVoiceMuted() || member.getAccess().isChatMuted() != silenced); i++) Thread.sleep(10);

        Assertions.assertTrue(member.getAccess().isVoiceMuted());
        Assertions.assertEquals(silenced, member.getAccess().isChatMuted());
    }

    /**
     * Staff read the reported line as the server signed it.
     * @param target The reported player's session.
     */

    private void checkReport(int target) throws Exception {
        JsonObject report = getItem("reports");
        Assertions.assertEquals(SUBJECT, report.get("subject").getAsLong());
        Assertions.assertEquals(1, report.getAsJsonArray("evidence").size());
        String record = report.getAsJsonArray("evidence").get(0).getAsJsonObject().get("record").getAsString();
        ChatText line = ChatText.read(new InputBuffer(Base64.getDecoder().decode(record)), 128);
        Assertions.assertEquals(new ChatText(target, 0, "Test message"), line);
    }

    /**
     * A report from a current game goes to the API's queue, and its sender gains and loses roles live.
     * @param scope The server's registration.
     * @param target The reported player's session.
     */

    private void checkQueue(String scope, int target) throws Exception {
        try (GameClient watcher = network.openGame()) {
            int self = watcher.enterLobby(network.createSession(WATCHER), false, CapabilityConstants.EXT_ADMIN | CapabilityConstants.EXT_MODERATOR);
            watcher.receiveParty(Opcodes.Party.ROLES);
            OutgoingPacket report = createReport(target);
            watcher.send(report);
            InputBuffer reply = watcher.receive(Packets.GAME_ADMIN);
            Assertions.assertEquals(0, reply.readUnsignedByte());
            Assertions.assertEquals(1, reply.readUnsignedByte());

            JsonObject submitted = getItem("reports");
            Assertions.assertEquals(self, submitted.get("reporterSession").getAsInt());
            Assertions.assertEquals(target, submitted.get("subjectSession").getAsInt());
            Assertions.assertEquals(scope, submitted.get("scope").getAsString());
            network.post("reports/" + submitted.get("id").getAsString() + "/review", Map.of("decision", "dismiss", "reason", "Reviewed"));
            watcher.send(report);
            Assertions.assertEquals(0, watcher.receive(Packets.GAME_ADMIN).readUnsignedShort());

            checkLiveRoles(watcher, self, target, scope);
        }
    }

    /**
     * One connection sees a grant for its server, a promotion, a revocation and a grant that runs out.
     * @param watcher The player whose role changes.
     * @param self Its session.
     * @param target Another player's session.
     * @param scope The server's registration.
     */

    private void checkLiveRoles(GameClient watcher, int self, int target, String scope) throws Exception {
        network.post("admins", Map.of("account", WATCHER, "role", "moderator", "scopes", List.of(scope)));
        Assertions.assertEquals(POWERS, watcher.awaitRole(self, target, MODERATOR_BADGE));
        network.post("admins", Map.of("account", WATCHER, "role", "admin"));
        Assertions.assertEquals(POWERS, watcher.awaitRole(self, target, ADMIN_BADGE) & POWERS);
        network.request("DELETE", "admins", Map.of("account", WATCHER));
        Assertions.assertEquals(REPORTING, watcher.awaitRole(self, target, PLAYER_BADGE));

        String end = Instant.now().plusSeconds(2).toString();
        network.post("admins", Map.of("account", WATCHER, "role", "moderator", "expiresAt", end));
        Assertions.assertEquals(POWERS, watcher.awaitRole(self, target, MODERATOR_BADGE));
        Assertions.assertEquals(REPORTING, watcher.awaitRole(self, target, PLAYER_BADGE));
    }

    /**
     * Two players with a score share a hidden room for trusted players.
     * @param host The player who opens it.
     * @param friend The player who is invited.
     */

    private static void checkTrustedRoom(GameClient host, GameClient friend) throws Exception {
        // Allow a heartbeat and score refresh to cross both TLS links.
        for (int i = 0; i < 100 && !(HubTrust.isTrusted(STAFF) && HubTrust.isTrusted(SUBJECT)); i++) Thread.sleep(100);

        Assertions.assertTrue(HubTrust.isTrusted(STAFF));
        Assertions.assertTrue(HubTrust.isTrusted(SUBJECT));
        Assertions.assertFalse(HubTrust.isTrusted(0));
        String code = host.createTrustedRoom();
        Assertions.assertEquals(code, friend.joinByInvitation(code));
    }

    /**
     * A drained server ends its rooms and opens no more, and a ban ends the connection.
     * @param player The player's game.
     * @param room The player's room.
     */

    private void checkShutdown(GameClient player, String room) throws Exception {
        network.post("servers/" + region + "/drain", Map.of());
        network.post("rooms/" + room + "/close", Map.of("reason", "Maintenance"));
        Assertions.assertEquals(Opcodes.Party.END.ordinal(), player.receive(Packets.PARTY).readUnsignedByte());
        player.send(new PartyPacket(Opcodes.Party.CREATE));
        Assertions.assertEquals(Opcodes.Error.TRY_LATER.ordinal(), player.receive(Packets.ERROR).readUnsignedByte());
        network.post("bans", Map.of("target", "account", "value", Long.toString(PLAYER), "duration", 60, "reason", "Test enforcement"));
        Assertions.assertTrue(player.isClosed());
    }

    /**
     * The banned player's session no longer counts.
     * @param session The game session.
     */

    private void checkBannedSession(String session) throws Exception {
        try (GameClient denied = network.openGame()) {
            denied.greet();
            denied.send(new AccountPacket(Opcodes.Account.TOKEN, session));
            Assertions.assertEquals(Opcodes.Error.SESSION_INVALID.ordinal(), denied.receive(Packets.ERROR).readUnsignedByte());
        }
    }

    /**
     * The host's command takes a name away through the API's real link, and only once.
     */

    private static void checkNameRemoval() {
        Directory directory = DirectoryController.getDirectory();
        TestIdentity nick = TestIdentity.nick();
        nick.reserve(directory, Instant.now().getEpochSecond());
        long id = directory.getLog().find("Nick").id();
        NameRemoval removal = new NameRemoval(id, "Nick", "Name rule");
        Assertions.assertEquals("OK", RemoveName.execute(removal));
        Assertions.assertEquals("", directory.getLog().find("#" + id).name());
        Assertions.assertEquals("STALE_REVISION", RemoveName.execute(removal));
    }

    /**
     * @param target The reported player's session.
     * @return A report as current games send it.
     */

    private static OutgoingPacket createReport(int target) {
        OutgoingPacket report = new OutgoingPacket(Packets.REPORT.ordinal(), 0);
        report.writeInt(target);
        report.writeUnsignedByte(3);
        report.writeUnsignedByte(0);
        report.writeString("Spam");
        report.writeUnsignedByte(0);
        report.writeInt(0);
        report.writeUnsignedByte(255);
        report.writeUnsignedByte(0);
        return report;
    }

    /**
     * @param path A list under /v1.
     * @return Its first item.
     */

    private JsonObject getItem(String path) throws Exception {
        return network.get(path).getAsJsonArray("items").get(0).getAsJsonObject();
    }

    /**
     * Waits for the server's next report to reach the API.
     * @param path A list under /v1.
     * @return Its first item.
     */

    private JsonObject awaitItem(String path) throws Exception {
        for (int i = 0; i < 60; i++) {
            if (network.get("health").get("hub").getAsString().equals("UP") && !network.get(path).getAsJsonArray("items").isEmpty()) return getItem(path);

            Thread.sleep(200);
        }

        throw new AssertionError("Nothing reached " + path + ".");
    }

    /**
     * Waits until the API knows what a player shares.
     * @param session The player's session.
     * @return The session as staff see it.
     */

    private JsonObject awaitMachine(int session) throws Exception {
        for (int i = 0; i < 60; i++) {
            for (JsonElement row : network.get("sessions/live").getAsJsonArray("items")) {
                JsonObject item = row.getAsJsonObject();
                if (item.get("session").getAsInt() == session && item.has("platform")) return item;
            }

            Thread.sleep(100);
        }

        throw new AssertionError("Session " + session + " never showed its machine.");
    }

    /** A temporary folder close to the working directory. */

    static final class ShortDirectory implements TempDirFactory {
        /**
         * @param element Unused.
         * @param context Unused.
         * @return A folder JUnit deletes.
         * @throws IOException If it cannot be created.
         */

        @Override
        public Path createTempDirectory(AnnotatedElementContext element, ExtensionContext context) throws IOException {
            return Files.createTempDirectory(Path.of("services/api/build"), "net");
        }
    }
}
