package com.openrac.api.service.web;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.TestIdentity;
import com.openrac.api.WebTestBase;
import com.openrac.api.utils.auth.Secrets;

import java.util.Map;

/**
 * Changing a password, recovery codes and the proof each needs.
 */

@DisplayName("Website credentials")
class WebCredentialServiceTests extends WebTestBase {
    @Test
    @DisplayName("Password rotation and single-use recovery end previous sessions")
    void testRecovery() {
        JsonObject first = register("River");
        String code = first.getAsJsonArray("recoveryCodes").get(0).getAsString();
        Assertions.assertEquals(10, first.getAsJsonArray("recoveryCodes").size());
        JsonObject other = post("login", Map.of("name", "river", "password", password));
        Assertions.assertEquals(2, get("me/sessions").getAsJsonArray("items").size());
        request(200, "DELETE", "me/sessions", Map.of());
        String original = bearer;
        bearer = "Bearer " + other.get("token").getAsString();
        request(401, "GET", "me", null);
        bearer = original;
        request(401, "POST", "password", Map.of("newPassword", Secrets.createToken()));
        request(401, "POST", "recovery-codes", Map.of("password", "wrong"));
        JsonObject next = post("password", Map.of("oldPassword", password, "newPassword", Secrets.createToken()));
        request(401, "GET", "me", null);
        Map<String, String> reset = Map.of("name", "River", "newPassword", password, "code", code);
        JsonObject recovered = post("password/reset", reset);
        request(401, "POST", "password/reset", reset);
        bearer = "Bearer " + next.get("token").getAsString();
        request(401, "GET", "me", null);
        bearer = "Bearer " + recovered.get("token").getAsString();
        Assertions.assertEquals(10, post("recovery-codes", Map.of("password", password)).getAsJsonArray("recoveryCodes").size());
        String export = get("me/export").toString();
        Assertions.assertFalse(export.contains(password) || export.contains(code) || export.contains("token"));
        post("logout", Map.of());
        request(401, "GET", "me", null);
    }

    @Test
    @DisplayName("Recovery stops at 100 failures on a name across addresses")
    void testDistributedFailures() {
        Map<String, String> attempt = Map.of("name", "River", "code", "absent");
        for (int i = 0; i < 100; i++) {
            address = "192.0.2." + i;
            request(401, "POST", "password/reset", attempt);
        }
        address = "192.0.2.111";
        request(429, "POST", "password/reset", attempt);
        request(401, "POST", "login", Map.of("name", "River", "password", password));
    }

    @Test
    @DisplayName("A session cannot bypass confirmation failures by changing its address")
    void testConfirmationLimit() {
        register("River");
        for (int i = 0; i < 10; i++) {
            address = "192.0.2." + i;
            request(401, "POST", "recovery-codes", Map.of("password", "bad"));
        }
        request(429, "DELETE", "me", Map.of("password", password));
        post("login", Map.of("name", "River", "password", password));
    }

    @Test
    @DisplayName("Only a fresh launcher approval can replace the current password")
    void testFreshness() {
        TestIdentity identity = TestIdentity.nick();
        register("Nick");
        identity.publish(directory, now);
        Assertions.assertThrows(IllegalArgumentException.class, () -> identity.claim(directory, "incorrect", now));
        Assertions.assertFalse(get("me").get("keyBound").getAsBoolean());
        identity.claim(directory, password, now);
        JsonObject start = post("login/launcher", Map.of());
        String code = start.get("code").getAsString();
        String path = "login/launcher/" + start.get("id").getAsString();
        Assertions.assertThrows(IllegalArgumentException.class, () -> directory.request("web:" + code, "", now + 120));
        Assertions.assertEquals(403, api.handle("GET", "/v1/web/" + path, "192.0.2.14",
                "Bearer " + start.get("pollToken").getAsString(), false, "", "https://wrong.example").status());
        storage.getSql().update("UPDATE web_sessions SET method = 'launcher', issued = ?", System.currentTimeMillis() - 301000);
        request(401, "POST", "password", Map.of("newPassword", Secrets.createToken()));
        request(401, "POST", "recovery-codes", Map.of());
        storage.getSql().update("UPDATE web_sessions SET expires = 0");
        request(401, "GET", "me", null);
    }
}
