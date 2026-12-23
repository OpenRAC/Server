package com.openrac.api.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;
import com.openrac.api.utils.auth.Secrets;
import com.openrac.common.utils.auth.PlayerKeys;

import java.util.Map;

/**
 * How long a staff session lasts, and what it says about its operator.
 */

@DisplayName("Staff session")
class StaffSessionControllerTests extends StaffTestBase {
    private static final int SCHEME = "Bearer ".length();
    private static final long IDLE_LIMIT = 1_800_000;
    private static final long MAX_AGE = 43_200_000;

    @Test
    @DisplayName("Logout, idle timeout, maximum age and hashed bearer storage")
    void testSession() {
        enroll();
        String stored = sql.queryOne("SELECT token_hash FROM admin_sessions", row -> row.getString(1));
        Assertions.assertTrue(Secrets.isEqual(PlayerKeys.hash(authorization.substring(SCHEME)), stored));
        Assertions.assertEquals("owner", get("auth/me").get("role").getAsString());

        api.poll();
        clock.advance(IDLE_LIMIT - 1000);
        // An open page must not keep its session alive.
        Assertions.assertEquals(200, send("GET", "events/stream", PEER, false, "").status());
        clock.advance(1000);
        request(401, "GET", "auth/me", null);

        sql.update("UPDATE admin_sessions SET issued = ?, touched = ?", clock.millis() - MAX_AGE, clock.millis());
        request(401, "GET", "auth/me", null);
        sql.update("UPDATE admin_sessions SET issued = ?", clock.millis());
        post("auth/logout", Map.of());
        request(401, "GET", "auth/me", null);
    }

    @Test
    @DisplayName("An operator learns what its role allows")
    void testPermissions() {
        enroll();
        for (Role role : Role.values()) {
            setRole(role);
            Assertions.assertEquals(role.getPermissions().size(), get("auth/me").getAsJsonArray("permissions").size());
        }
    }
}
