package com.openrac.api.service.web;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.WebTestBase;
import com.openrac.api.utils.auth.Secrets;

import java.time.Instant;
import java.util.Map;

/**
 * Signing in by password and what repeated failures cost.
 */

@DisplayName("Website sign-in")
class WebSignInServiceTests extends WebTestBase {
    @Test
    @DisplayName("Unknown and wrong password responses agree and share the account wait")
    void testThrottle() {
        register("River");
        JsonObject failure = request(401, "POST", "login", Map.of("name", "Nobody", "password", "wrong"));
        for (int i = 0; i < 10; i++) Assertions.assertEquals(failure, request(401, "POST", "login", Map.of("name", "River", "password", "wrong")));
        request(429, "POST", "login", Map.of("name", "river", "password", password));
    }

    @Test
    @DisplayName("Success clears a pair and password failures never block recovery or another address")
    void testFailureWindows() {
        String code = register("River").getAsJsonArray("recoveryCodes").get(0).getAsString();
        Map<String, String> valid = Map.of("name", "river", "password", password);
        Map<String, String> wrong = Map.of("name", "River", "password", "wrong");
        for (int i = 0; i < 9; i++) request(401, "POST", "login", wrong);
        for (int i = 0; i < 11; i++) post("login", valid);
        for (int i = 0; i < 10; i++) request(401, "POST", "login", wrong);
        request(429, "POST", "login", valid);
        address = "192.0.2.15";
        post("login", valid);
        address = "192.0.2.14";
        request(429, "POST", "login", valid);
        post("password/reset", Map.of("name", "River", "code", code, "newPassword", Secrets.createToken()));
    }

    @Test
    @DisplayName("A successful login renews an unbound name for 30 days and expiry leaves no hold")
    void testIdleNames() {
        register("River");
        Instant deadline = Instant.ofEpochSecond(now + 30L * 86400);
        Assertions.assertEquals(deadline, Instant.parse(get("me").get("nameReservedUntil").getAsString()));
        now += 86400;
        post("login", Map.of("name", "River", "password", password));
        Assertions.assertEquals(deadline.plusSeconds(86400), Instant.parse(get("me").get("nameReservedUntil").getAsString()));
        directory.expireReservations(deadline);
        Assertions.assertNotNull(accounts.getAccounts().find("River"));
        request(401, "POST", "login", Map.of("name", "River", "password", "wrong"));
        directory.expireReservations(deadline.plusSeconds(86400));
        Assertions.assertNull(accounts.getAccounts().find("River"));
        Assertions.assertEquals("free", directory.getNameStatus("River", "", now).getCode());
        Assertions.assertEquals("free", directory.getNameStatus("R1ver", "", now).getCode());
        Assertions.assertTrue(accounts.getReservations().findHolds().isEmpty());
        request(401, "GET", "me", null);
    }
}
