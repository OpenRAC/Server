package com.openrac.api;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;

import com.openrac.api.database.Storage;
import com.openrac.api.net.http.ApiResponse;
import com.openrac.api.net.hub.HubLink;
import com.openrac.api.utils.JsonUtils;
import com.openrac.api.utils.auth.Secrets;
import com.openrac.common.database.staff.StaffSessionDao;
import com.openrac.common.database.stats.MemoryStatsDao;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.servers.NetworkSnapshot;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;
import com.openrac.common.net.packets.model.web.WebOperation;
import com.openrac.common.net.packets.model.web.WebReply;
import com.openrac.common.net.packets.model.web.WebRequest;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.hub.controllers.AccountController;
import com.openrac.hub.controllers.StatsController;
import com.openrac.hub.database.HubStorage;
import com.openrac.hub.database.MemoryHubStorage;
import com.openrac.hub.directory.Directory;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Map;

/**
 * Sends browser requests through the real router to the hub's real name directory. Only the link
 * between the two is replaced.
 */

public abstract class WebTestBase {
    protected static final String ORIGIN = "http://localhost:3000";
    protected final MemoryHubStorage accounts = new MemoryHubStorage();
    protected final String password = Secrets.createToken();
    protected long now = System.currentTimeMillis() / 1000;
    protected Storage storage;
    protected Directory directory;
    protected TestApi api;
    protected List<ServerSnapshot> servers = List.of();
    protected String bearer = "";
    protected String address = "192.0.2.14";

    /**
     * Starts an API and a hub directory without a database.
     * @throws Exception If a key cannot be made.
     */

    @BeforeEach
    protected void open() throws Exception {
        AccountController.setStorage(accounts);
        StatsController.setStats(new MemoryStatsDao());
        start(new Storage("", "", ""), accounts, TestKeys.create());
    }

    /**
     * Stops what the test last started.
     */

    @AfterEach
    protected void close() {
        stop();
    }

    /**
     * @param storage The API's database.
     * @param store Where the hub keeps accounts.
     * @param key The network's key.
     */

    protected void start(Storage storage, HubStorage store, ServerKey key) {
        this.storage = storage;
        directory = new Directory(store, key);
        api = new TestApi(storage, key, new DirectoryLink(), Clock.systemUTC());
    }

    /**
     * Releases the API's database and the directory's log.
     */

    protected void stop() {
        storage.close();
        directory.getLog().close();
    }

    /**
     * Sends one request as the current browser.
     * @param status The expected status.
     * @param method The verb.
     * @param path The path under /v1/web, or under /v1 with a leading slash.
     * @param body The JSON body, or null for none.
     * @return The parsed answer.
     */

    protected JsonObject request(int status, String method, String path, Object body) {
        String route = path.startsWith("/") ? path : "/web/" + path;
        ApiResponse result = api.handle(method, "/v1" + route, address, bearer, true, body == null ? "" : JsonUtils.toJson(body), ORIGIN);
        Assertions.assertEquals(status, result.status(), method + " " + path);
        return JsonParser.parseString(result.body()).getAsJsonObject();
    }

    /**
     * @param path A path, see {@link #request}.
     * @return The answer, which must be a success.
     */

    protected JsonObject get(String path) {
        return request(200, "GET", path, null);
    }

    /**
     * @param path A path, see {@link #request}.
     * @param body The JSON body.
     * @return The answer, which must be a success.
     */

    protected JsonObject post(String path, Object body) {
        return request(200, "POST", path, body);
    }

    /**
     * Solves the puzzle a registration needs.
     * @param name The name to reserve.
     * @param secret Its password.
     * @return A registration body that is valid once.
     */

    protected Map<String, String> createRegistration(String name, String secret) {
        String challenge = get("names/" + name).get("challenge").getAsString();
        int work = 0;

        while (!PlayerKeys.hash(challenge + ":" + work).startsWith("0000")) work++;

        return Map.of("name", name, "password", secret, "challenge", challenge, "work", Integer.toString(work));
    }

    /**
     * Registers a name with the shared password and signs this browser in.
     * @param name The name to reserve.
     * @return The registration's answer.
     */

    protected JsonObject register(String name) {
        JsonObject result = post("register", createRegistration(name, password));
        bearer = "Bearer " + result.get("token").getAsString();
        return result;
    }

    /**
     * Opens a staff session without its sign-in.
     * @param account An account with a role.
     * @return Its Authorization header.
     */

    protected String createStaffSession(long account) {
        return createStaffSession(account, false);
    }

    /**
     * Opens a staff session without its sign-in.
     * @param account An account with a role.
     * @param launcher Whether the launcher's key signed for it.
     * @return Its Authorization header.
     */

    protected String createStaffSession(long account, boolean launcher) {
        String token = Secrets.createToken();
        new StaffSessionDao(storage.getSql()).insert(PlayerKeys.hash(token), account, launcher, System.currentTimeMillis());
        return "Bearer " + token;
    }

    /**
     * Moves Nick's website name onto its launcher's key.
     */

    protected void bindNick() {
        TestIdentity.nick().bind(directory, password, now);
    }

    /**
     * Moves Clank's website name onto its launcher's key.
     */

    protected void bindClank() {
        TestIdentity.clank().bind(directory, password, now);
    }

    /**
     * Signs this browser in with Nick's key.
     */

    protected void signInByLauncher() {
        JsonObject start = post("login/launcher", Map.of());
        TestIdentity identity = TestIdentity.nick();
        String ask = "web:" + start.get("code").getAsString();
        String fields = ":" + identity.getRoot() + ":" + identity.device().publicKey();
        String signature = identity.device().sign((directory.request(ask, "", now) + fields).getBytes(StandardCharsets.UTF_8));
        directory.request(ask + fields + ":" + signature, "", now);
        bearer = "Bearer " + start.get("pollToken").getAsString();
        bearer = "Bearer " + get("login/launcher/" + start.get("id").getAsString()).get("token").getAsString();
    }

    /**
     * The hub's directory without a network in between.
     */

    protected final class DirectoryLink implements HubLink {
        /**
         * @param after Ignored, because these tests report no events.
         * @return The servers the test chose.
         */

        @Override
        public NetworkSnapshot snapshot(long after) {
            return new NetworkSnapshot("test", servers, List.of(), List.of());
        }

        /**
         * @param command A staff command.
         * @return Always a success.
         */

        @Override
        public String execute(AdminCommand command) {
            return "OK";
        }

        /**
         * @return The secret both sides hash addresses with.
         */

        @Override
        public String networkKey() {
            return directory.getNetworkKey();
        }

        /**
         * @param request An account operation.
         * @return The real directory's reply.
         */

        @Override
        public WebReply web(WebRequest request) {
            // The hub must never learn a browser's address.
            if (request.operation() == WebOperation.START) {
                Assertions.assertFalse(request.value().contains(address));
                Assertions.assertTrue(request.value().matches("[A-Z2-7]{8}:[0-9a-f]{64}:" + ORIGIN));
            }

            return directory.web(request, now);
        }

        /**
         * Nothing to close.
         */

        @Override
        public void close() {}
    }
}
