package com.openrac.api;

import at.favre.lib.crypto.bcrypt.BCrypt;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;

import com.openrac.api.database.Storage;
import com.openrac.api.model.auth.Role;
import com.openrac.api.net.http.ApiResponse;
import com.openrac.api.service.history.TelemetryService;
import com.openrac.api.utils.JsonUtils;
import com.openrac.api.utils.auth.AuthenticatorCodes;
import com.openrac.api.utils.auth.Secrets;
import com.openrac.common.database.Sql;
import com.openrac.common.model.fairplay.Evidence;
import com.openrac.common.net.packets.model.events.EventEntry;
import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.common.net.packets.model.events.ServerEvent;
import com.openrac.common.net.packets.model.moderation.ActionSubmission;
import com.openrac.common.net.packets.model.moderation.GameAction;
import com.openrac.common.net.packets.model.moderation.GameOperation;
import com.openrac.common.net.packets.model.moderation.ReportEvidence;
import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.common.net.packets.model.servers.NetworkSnapshot;
import com.openrac.common.system.constants.EvidenceConstants;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.controllers.AccountController;
import com.openrac.hub.database.MemoryHubStorage;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Sends staff requests through the real router. An owner called Operator and a player called Player
 * exist, and the hub shows one busy server.
 */

public abstract class StaffTestBase {
    protected static final String PEER = "192.0.2.7";
    protected static final long OPERATOR = 1;
    protected static final long PLAYER = 2;
    private static final int HASH_COST = 4; // The lowest bcrypt takes, since nobody attacks a test.
    private static final int CODE_MILLIS = 30_000;
    protected final String password = Secrets.createToken().substring(0, 24);
    protected final MutableClock clock = new MutableClock();
    protected final BusyHub hub = new BusyHub();
    protected Storage storage;
    protected Sql sql;
    protected TestApi api;
    protected String authorization = "";

    /**
     * Starts an API over empty tables.
     * @throws Exception If a key cannot be made.
     */

    @BeforeEach
    protected void open() throws Exception {
        MemoryHubStorage accounts = new MemoryHubStorage();
        AccountController.setStorage(accounts);
        String hash = BCrypt.withDefaults().hashToString(HASH_COST, password.toCharArray());
        accounts.getAccounts().insert("Operator", hash);
        accounts.getAccounts().insert("Player", hash);
        storage = new Storage("", "", "");
        sql = storage.getSql();
        StaffGrants.grant(storage, OPERATOR, Role.OWNER);
        api = new TestApi(storage, TestKeys.create(), hub, clock);
    }

    /**
     * Stops the API and forgets its accounts.
     */

    @AfterEach
    protected void close() {
        storage.close();
        AccountController.setStorage(new MemoryHubStorage());
    }

    /**
     * @param status The expected status.
     * @param method The verb.
     * @param path The path under /v1.
     * @param body The JSON body, or null for none.
     * @return The parsed answer.
     */

    protected JsonObject request(int status, String method, String path, Object body) {
        ApiResponse result = send(method, path, PEER, true, body == null ? "" : JsonUtils.toJson(body));
        Assertions.assertEquals(status, result.status(), method + " " + path);
        return JsonParser.parseString(result.body()).getAsJsonObject();
    }

    /**
     * @param method The verb.
     * @param path The path under /v1.
     * @param ip The caller's address.
     * @param administrative Whether the header that proves a deliberate call is present.
     * @param body The body as sent.
     * @return The router's answer.
     */

    protected ApiResponse send(String method, String path, String ip, boolean administrative, String body) {
        return api.handle(method, "/v1/" + path, ip, authorization, administrative, body);
    }

    /**
     * @param path The path under /v1.
     * @return The answer, which must be a success.
     */

    protected JsonObject get(String path) {
        return request(200, "GET", path, null);
    }

    /**
     * @param path The path under /v1.
     * @param body The JSON body.
     * @return The answer, which must be a success.
     */

    protected JsonObject post(String path, Object body) {
        return request(200, "POST", path, body);
    }

    /**
     * @param path A list under /v1.
     * @param index A position in it.
     * @return That item.
     */

    protected JsonObject getItem(String path, int index) {
        return get(path).getAsJsonArray("items").get(index).getAsJsonObject();
    }

    /**
     * @param path A list under /v1.
     * @return How many items its first page holds.
     */

    protected int countItems(String path) {
        return get(path).getAsJsonArray("items").size();
    }

    /**
     * @param query A statement that counts.
     * @param parameters Its values.
     * @return The count.
     */

    protected int count(String query, Object... parameters) {
        return sql.queryOne(query, row -> row.getInt(1), parameters);
    }

    /**
     * Signs the operator in with its password.
     * @return The answer, which asks for a second factor.
     */

    protected JsonObject signIn() {
        return post("auth/login", Map.of("username", "Operator", "password", password));
    }

    /**
     * Signs the operator in and sets up its authenticator. Later requests carry the session.
     */

    protected void enroll() {
        JsonObject challenge = signIn();
        Assertions.assertEquals("totp_setup_required", challenge.get("status").getAsString());
        JsonObject session = post("auth/totp/setup", createSetup(challenge));
        authorization = "Bearer " + session.get("token").getAsString();
    }

    /**
     * Enrolls the operator and polls the hub once.
     */

    protected void connect() {
        enroll();
        api.poll();
        Assertions.assertTrue(api.getServices().getNetworkServices().getState().isOnline());
    }

    /**
     * @param challenge A sign-in that asks for a new authenticator.
     * @return The request that proves it was set up.
     */

    protected Map<String, String> createSetup(JsonObject challenge) {
        return Map.of("challenge", challenge.get("challenge").getAsString(), "code", createCode(TestApi.readSeed(challenge)));
    }

    /**
     * @param seed An authenticator's seed.
     * @return The code it shows now.
     */

    protected String createCode(byte[] seed) {
        return AuthenticatorCodes.create(seed, clock.millis() / CODE_MILLIS);
    }

    /**
     * Changes the operator's role without ending its session.
     * @param role The role under test.
     */

    protected void setRole(Role role) {
        sql.update("UPDATE admin_roles SET role_name = ? WHERE account_id = 1", role.name());
    }

    /**
     * @param scope The server's registration.
     * @param operation What the operator asks for in the game.
     * @param subject The device, key or network of a ban, else empty.
     * @param evidence The chat lines of a report.
     * @return The action against the player, as the server passes it on.
     */

    protected ActionSubmission createAction(String scope, GameOperation operation, String subject, List<ReportEvidence> evidence) {
        return new ActionSubmission(1, scope, new GameAction(UUID.randomUUID().toString(), operation, OPERATOR, 10, Roles.OWNER, PLAYER, 20, Roles.PLAYER,
                subject, "ABCDEF", 3600, "Conduct", evidence, "OK"));
    }

    /**
     * Records one player's claim against another, as it arrives from the hub.
     * @param server The server's registration.
     * @param sequence The event's number.
     * @param reporter Who claims it.
     * @return The flag it raised.
     */

    protected long recordClaim(int server, int sequence, long reporter) {
        long now = System.currentTimeMillis();
        byte[] sample = new byte[20];
        sample[13] = 3;
        Evidence evidence = new Evidence(42, 1, 44, 2, reporter, 8, 3, 0, Base64.getEncoder().encodeToString(sample));
        ServerEvent event = new ServerEvent(EventKind.SUSPICIOUS, "ABCDEF", PLAYER, 9, "SPEED", EvidenceConstants.CLAIM, 1, 0, now, null, evidence);
        NetworkSnapshot snapshot = new NetworkSnapshot(SilentHub.BOOT, List.of(), List.of(), List.of(new EventEntry(sequence, server, event)));
        new TelemetryService(storage, api.getServices().getHistoryServices().getTrust()).record(snapshot, now);
        return getItem("fairplay/flags?source=PLAYER_CLAIM&server=" + server, 0).get("id").getAsLong();
    }
}
