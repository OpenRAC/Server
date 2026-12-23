package com.openrac.api.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;

import java.util.List;
import java.util.Map;

/**
 * Roles on a single game server.
 */

@DisplayName("Server roles")
class ServerRoleControllerTests extends StaffTestBase {
    @Test
    @DisplayName("Scoped grants do not promote website staff or bypass the audit")
    void testScopedGrants() {
        connect();
        String scope = hub.snapshot(0).servers().getFirst().getScope();
        Map<String, Object> grant = Map.of("account", 2, "scope", scope, "role", "admin");
        for (Role role : List.of(Role.VIEWER, Role.MODERATOR, Role.ADMIN)) {
            setRole(role);
            request(403, "POST", "server-roles", grant);
            request(403, "GET", "server-roles", null);
            request(403, "POST", "ban-lists", Map.of());
        }

        setRole(Role.VIEWER);
        request(403, "GET", "appeals", null);
        request(403, "POST", "appeals", Map.of());
        request(403, "GET", "reports", null);

        setRole(Role.OWNER);
        post("server-roles", grant);
        Assertions.assertEquals(1, countItems("server-roles"));
        Assertions.assertEquals(1, countItems("admins"));
        Assertions.assertEquals(4, countItems("audit?action=SERVER_ROLE"));
    }
}
