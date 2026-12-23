package com.openrac.api.controllers;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.TestApi;
import com.openrac.api.utils.JsonUtils;
import com.openrac.api.utils.auth.Secrets;

import java.util.Map;

/**
 * Staff sign-in, from the password through the second factor.
 */

@DisplayName("Staff sign-in")
class StaffSignInControllerTests extends StaffTestBase {
    private static final String OTHER_PEER = "192.0.2.9";
    private static final long CODE_LIFETIME = 30_000;
    private static final long CHALLENGE_LIFETIME = 300_000;
    private static final long LOCKOUT = 600_001;

    @Test
    @DisplayName("Missing header, missing bearer, input types and audit failures")
    void testAccess() {
        request(401, "GET", "auth/me", null);
        Assertions.assertEquals(403, send("POST", "auth/login", PEER, false, "{}").status());
        Assertions.assertEquals(422, send("POST", "auth/login", PEER, true, "{\"a\":1,\"a\":2}").status());
        request(401, "POST", "auth/login", Map.of("username", "Player", "password", password));
        request(401, "POST", "auth/login", Map.of("username", "Operator", "password", Secrets.createToken()));
        Assertions.assertEquals(4, count("SELECT count(*) FROM admin_audit"));
    }

    @Test
    @DisplayName("Recovery and TOTP are single use and challenge failures consume the challenge")
    void testFactors() {
        JsonObject first = signIn();
        byte[] seed = TestApi.readSeed(first);
        Map<String, String> setup = createSetup(first);
        JsonObject session = post("auth/totp/setup", setup);
        String recovery = session.getAsJsonArray("recoveryCodes").get(0).getAsString();
        Assertions.assertEquals(10, session.getAsJsonArray("recoveryCodes").size());

        JsonObject login = signIn();
        Assertions.assertEquals("totp_required", login.get("status").getAsString());
        String challenge = login.get("challenge").getAsString();
        request(401, "POST", "auth/totp", Map.of("challenge", challenge, "code", setup.get("code")));
        request(401, "POST", "auth/totp", Map.of("challenge", challenge, "code", recovery));

        post("auth/totp", createAnswer(recovery));
        request(401, "POST", "auth/totp", createAnswer(recovery));
        clock.advance(CODE_LIFETIME);
        post("auth/totp", createAnswer(createCode(seed)));
        Assertions.assertFalse(sql.queryOne("SELECT sealed_seed FROM admin_totp", row -> row.getString(1)).contains(Secrets.toBase32(seed)));
        Assertions.assertEquals(9, count("SELECT count(*) FROM admin_recovery_codes"));
    }

    @Test
    @DisplayName("A password challenge is bound to the peer and expires after five minutes")
    void testChallenge() {
        String setup = JsonUtils.toJson(createSetup(signIn()));
        Assertions.assertEquals(401, send("POST", "auth/totp/setup", OTHER_PEER, true, setup).status());

        JsonObject late = signIn();
        clock.advance(CHALLENGE_LIFETIME);
        request(401, "POST", "auth/totp/setup", createSetup(late));
    }

    @Test
    @DisplayName("An account locks across addresses, and one peer cannot spray unrelated names")
    void testThrottle() {
        for (int i = 0; i < 5; i++) request(401, "POST", "auth/login", Map.of("username", "Operator", "password", Secrets.createToken()));

        String login = JsonUtils.toJson(Map.of("username", "operator", "password", password));
        Assertions.assertEquals(429, send("POST", "auth/login", OTHER_PEER, true, login).status());
        clock.advance(LOCKOUT);
        enroll();

        for (int i = 0; i < 30; i++) request(401, "POST", "auth/login", Map.of("username", "Unknown" + i, "password", Secrets.createToken()));

        request(429, "POST", "auth/login", Map.of("username", "Operator", "password", password));
    }

    /**
     * Signs in with the password again.
     * @param code A code for the second factor.
     * @return The request that finishes it.
     */

    private Map<String, String> createAnswer(String code) {
        return Map.of("challenge", signIn().get("challenge").getAsString(), "code", code);
    }
}
