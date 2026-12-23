package com.openrac.api.service.moderation;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;
import com.openrac.api.model.auth.StaffPrincipal;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.service.staff.AuthorityService;
import com.openrac.api.service.staff.ServerRoleService;
import com.openrac.common.moderation.Policies;
import com.openrac.common.net.packets.model.moderation.ActionSubmission;
import com.openrac.common.net.packets.model.moderation.GameOperation;
import com.openrac.common.net.packets.model.moderation.ReportEvidence;
import com.openrac.common.net.packets.model.moderation.Roles;
import com.openrac.common.net.packets.model.policy.ServerPolicy;
import com.openrac.common.utils.auth.PlayerKeys;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Reports, kicks, mutes and bans that players ask for from inside the game.
 */

@DisplayName("Game actions")
class GameActionServiceTests extends StaffTestBase {
    private static final String INSTALLATION = PlayerKeys.hash("installation");
    private final String scope = PlayerKeys.hash("region");
    private final long now = System.currentTimeMillis();
    private GameActionService actions;
    private ServerRoleService roles;

    @BeforeEach
    void prepare() {
        connect();
        actions = api.getServices().getModerationServices().getGameActions();
        roles = api.getServices().getStaffServices().getServerRoles();
    }

    @Test
    @DisplayName("Scoped actions recheck rank")
    void testRank() {
        ActionSubmission early = createAction(scope, GameOperation.BAN_DEVICE, INSTALLATION, List.of());
        Assertions.assertEquals("FORBIDDEN", actions.accept(sql, early, now));

        roles.assign(sql, scope, OPERATOR, Roles.OWNER);
        post("server-roles", Map.of("scope", scope, "account", 2, "role", "owner"));
        Assertions.assertEquals(2, countItems("server-roles"));
        Assertions.assertEquals("FORBIDDEN", accept(scope, GameOperation.MUTE_CHAT));
        request(403, "POST", "bans", Map.of("target", "account", "value", "2", "duration", 60, "reason", "Policy"));

        post("server-roles", Map.of("scope", scope, "account", 2, "role", "player"));
        Assertions.assertEquals("OK", accept(scope, GameOperation.MUTE_VOICE));
        ServerPolicy policy = Policies.load(sql);
        Assertions.assertEquals(now + Duration.ofHours(1).toMillis(), policy.forScope(scope).limits(PLAYER, "", null).voice());
        Assertions.assertEquals(0, policy.forScope(scope).limits(PLAYER, "", null).chat());
        Assertions.assertEquals(0, policy.forScope("other").limits(PLAYER, "", null).voice());
    }

    @Test
    @DisplayName("A repeated action is carried out and audited exactly once")
    void testRetry() throws Exception {
        roles.assign(sql, scope, OPERATOR, Roles.OWNER);
        ActionSubmission ban = createAction(scope, GameOperation.BAN_DEVICE, INSTALLATION, List.of());
        ActionSubmission key = createAction(scope, GameOperation.BAN_KEY, PlayerKeys.hash("root"), List.of());

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<String> first = pool.submit(() -> actions.accept(sql, ban, now));
            Future<String> retry = pool.submit(() -> actions.accept(sql, ban, now));
            Future<String> other = pool.submit(() -> actions.accept(sql, key, now));
            for (Future<String> answer : List.of(first, retry, other)) Assertions.assertEquals("OK", answer.get());
        }

        Assertions.assertEquals(2, count("SELECT count(*) FROM bans WHERE server_scope = ?", scope));
        Assertions.assertEquals(1, countItems("audit?action=BAN_DEVICE"));
    }

    @Test
    @DisplayName("Scoped kick checks only that server and protects website operators")
    void testProtection() {
        String first = PlayerKeys.hash("A");
        String second = PlayerKeys.hash("B");
        AuthorityService authority = api.getServices().getStaffServices().getAuthority();
        StaffPrincipal owner = new StaffPrincipal(OPERATOR, "Operator", Role.OWNER, "");
        roles.assign(sql, first, PLAYER, Roles.OWNER);
        Assertions.assertThrows(ApiException.class, () -> authority.requireAuthorityOver(sql, owner, PLAYER, first));
        Assertions.assertThrows(ApiException.class, () -> authority.requireAuthorityOver(sql, owner, PLAYER));
        Assertions.assertDoesNotThrow(() -> authority.requireAuthorityOver(sql, owner, PLAYER, second));

        roles.assign(sql, second, OPERATOR, Roles.OWNER);
        sql.update("INSERT INTO admin_roles VALUES (?, ?, ?, ?)", PLAYER, "OWNER", null, now);
        ServerPolicy policy = Policies.load(sql);
        Assertions.assertEquals(Roles.OWNER, policy.forScope(second).protection(PLAYER));
        Assertions.assertEquals(Roles.PLAYER, policy.forScope(second).role(PLAYER));
        Assertions.assertEquals(Roles.PLAYER, policy.forScope("").protection(PLAYER));
        Assertions.assertEquals("FORBIDDEN", accept(second, GameOperation.KICK));
    }

    @Test
    @DisplayName("Reports are filed once, keep their evidence out of the audit and refuse altered lines")
    void testReport() {
        ReportEvidence proof = new ReportEvidence(1, now, PlayerKeys.hash("cHJvb2Y="), "cHJvb2Y=");
        Assertions.assertEquals("OK", report(proof));
        Assertions.assertEquals("DUPLICATE", report(proof));
        Assertions.assertEquals("INVALID_INPUT", report(new ReportEvidence(1, now, proof.digest(), "forged")));

        Assertions.assertEquals(1, countItems("reports"));
        JsonObject saved = getItem("reports", 0);
        Assertions.assertEquals("ABCDEF", saved.get("room").getAsString());
        Assertions.assertEquals(10, saved.get("reporterSession").getAsInt());
        Assertions.assertEquals(20, saved.get("subjectSession").getAsInt());
        Assertions.assertEquals("PENDING", saved.get("status").getAsString());
        Assertions.assertFalse(get("audit").toString().contains(proof.record()));
    }

    @Test
    @DisplayName("Reports expire, and the audit of them stays")
    void testExpiry() {
        ReportEvidence proof = new ReportEvidence(1, now, PlayerKeys.hash("cHJvb2Y="), "cHJvb2Y=");
        report(proof);
        report(proof);
        report(new ReportEvidence(1, now, proof.digest(), "forged"));

        actions.deleteExpired(sql, now + Duration.ofDays(90).toMillis());
        Assertions.assertEquals(0, count("SELECT count(*) FROM player_reports"));
        Assertions.assertEquals(3, count("SELECT count(*) FROM admin_audit WHERE action = 'REPORT'"));
        actions.deleteExpired(sql, now + Duration.ofDays(366).toMillis());
        Assertions.assertEquals(3, count("SELECT count(*) FROM admin_audit WHERE action = 'REPORT'"));
    }

    /**
     * @param server The server's registration.
     * @param operation What the operator does to the player there.
     * @return The outcome.
     */

    private String accept(String server, GameOperation operation) {
        return actions.accept(sql, createAction(server, operation, "", List.of()), now);
    }

    /**
     * @param line The chat line that proves it.
     * @return The outcome of the operator's report against the player.
     */

    private String report(ReportEvidence line) {
        return actions.accept(sql, createAction(scope, GameOperation.REPORT, "", List.of(line)), now);
    }
}
