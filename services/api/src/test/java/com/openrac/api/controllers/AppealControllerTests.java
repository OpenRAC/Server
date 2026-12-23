package com.openrac.api.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;

import java.util.Map;

/**
 * Appeals against bans, filed and decided by staff.
 */

@DisplayName("Appeals")
class AppealControllerTests extends StaffTestBase {
    @Test
    @DisplayName("Appeals use the same ban and can only be decided once")
    void testDecision() {
        connect();
        String ban = post("bans", Map.of("target", "ip_prefix", "value", "2001:db8::2/64", "duration", 300, "reason", "Review")).get("id").getAsString();
        String appeal = post("appeals", Map.of("ban", ban, "message", "Shared network")).get("id").getAsString();
        Map<String, Object> decision = Map.of("id", appeal, "accept", true, "reason", "Verified");
        setRole(Role.MODERATOR);
        request(403, "POST", "appeals", decision);
        setRole(Role.ADMIN);
        post("appeals", decision);
        request(404, "POST", "appeals", decision);
        Assertions.assertTrue(get("appeals").toString().contains("ACCEPT"));
        Assertions.assertNotNull(sql.queryOne("SELECT revoked FROM bans WHERE id = ?", row -> row.getObject(1), ban));
    }
}
