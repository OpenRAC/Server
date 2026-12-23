package com.openrac.api.net.netty.handlers;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.TransportTestBase;
import com.openrac.api.model.auth.Role;

import java.util.Map;

/**
 * Staff requests as they arrive on the wire.
 */

@DisplayName("HTTP transport")
class HttpRequestHandlerTests extends TransportTestBase {
    @Test
    @DisplayName("Signing in, reading and signing out carry only JSON, and roles are enforced")
    void testJsonSession() {
        exchange(404, "/", null);
        exchange(404, "/admin/", null);
        exchange(404, "/admin/admin.js", null);
        exchangeJson(401, "auth/me", null);

        JsonObject challenge = exchangeJson(200, "auth/login", Map.of("username", "Operator", "password", password));
        JsonObject session = exchangeJson(200, "auth/totp/setup", createSetup(challenge));
        Assertions.assertEquals(10, session.getAsJsonArray("recoveryCodes").size());
        authorization = "Bearer " + session.get("token").getAsString();
        Assertions.assertEquals("owner", exchangeJson(200, "auth/me", null).get("role").getAsString());

        setRole(Role.VIEWER);
        exchangeJson(403, "reports", null);
        exchangeJson(403, "events/stream?chat=true", null);
        exchangeJson(403, "players/2/mute", Map.of("duration", 60));
        exchangeJson(200, "auth/logout", Map.of());
        exchangeJson(401, "auth/me", null);
    }
}
