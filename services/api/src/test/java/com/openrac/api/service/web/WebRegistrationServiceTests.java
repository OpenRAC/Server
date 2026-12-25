package com.openrac.api.service.web;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.WebTestBase;
import com.openrac.api.utils.JsonUtils;
import com.openrac.common.net.packets.model.admin.AdminAction;
import com.openrac.common.net.packets.model.admin.AdminCommand;
import com.openrac.common.net.packets.model.policy.ServerPolicy;
import com.openrac.common.net.packets.model.policy.ServerSettings;
import com.openrac.hub.controllers.PolicyController;

import java.util.List;
import java.util.Map;

/**
 * Reserving a name: the puzzle, the rules for names and passwords, and the allowances.
 */

@DisplayName("Website registration")
class WebRegistrationServiceTests extends WebTestBase {
    @Test
    @DisplayName("Origin, work, spelling, common passwords, cooldown and deletion")
    void testReservation() {
        for (String origin : List.of("", "null", "https://wrong.example"))
            Assertions.assertEquals(403, api.handle("POST", "/v1/web/login", "local", "", true, "{}", origin).status());
        Assertions.assertEquals("invalid", get("names/Server").get("status").getAsString());
        Assertions.assertEquals("free", get("names/Test%20One").get("status").getAsString());
        request(422, "POST", "register", Map.of("name", "Nick", "password", password, "challenge", "x", "work", "0"));
        for (String weak : List.of("password123", "short"))
            request(422, "POST", "register", createRegistration("Nick", weak));

        Map<String, String> registration = createRegistration("Nick", password);
        JsonObject result = post("register", registration);
        request(422, "POST", "register", registration);
        bearer = "Bearer " + result.get("token").getAsString();
        Assertions.assertNull(accounts.getAccounts().find("Nick").passwordHash());
        Assertions.assertEquals("close", get("names/N1ck").get("status").getAsString());
        Assertions.assertEquals("taken", directory.getNameStatus("nick", "", now).getCode());
        Assertions.assertFalse(get("me").get("keyBound").getAsBoolean());
        Assertions.assertTrue(get("me").has("nameReservedUntil"));
        post("me/name", Map.of("name", "River"));
        Assertions.assertEquals("River", get("me").get("name").getAsString());
        request(409, "POST", "me/name", Map.of("name", "Next"));
        post("me/name", Map.of("name", "Nick"));
        request(409, "POST", "me/name", Map.of("name", "River"));
        Assertions.assertEquals("Nick", get("me").get("name").getAsString());
        request(401, "DELETE", "me", Map.of("password", "wrong"));
        request(200, "DELETE", "me", Map.of("password", password));
        request(401, "GET", "me", null);
        Assertions.assertNull(accounts.getAccounts().find("Nick"));
        Assertions.assertEquals("taken", directory.getNameStatus("River", "", now).getCode());
        Assertions.assertEquals("free", directory.getNameStatus("River", "", now + 31 * 86400).getCode());
    }

    @Test
    @DisplayName("Closed sign-ups are not a spent allowance")
    void testClosedRegistrations() {
        ServerSettings closed = new ServerSettings("", false, false, "", 0, 0);
        PolicyController.install(new AdminCommand(0, AdminAction.POLICY, 0, "", 0, "", new ServerPolicy(closed, List.of())));

        try {
            JsonObject error = request(409, "POST", "register", createRegistration("Nick", password)).getAsJsonObject("error");
            Assertions.assertEquals("SIGNUPS_CLOSED", error.get("code").getAsString());
        } finally {
            PolicyController.install(new AdminCommand(0, AdminAction.POLICY, 0, "", 0, "", ServerPolicy.open));
        }
    }

    @Test
    @DisplayName("Five successful registrations per day share an IPv6 network")
    void testDailyRegistrations() {
        address = "2001:db8::1";
        request(422, "POST", "register", createRegistration("River", "short"));
        for (String name : List.of("Nick", "Moss", "Clank", "River", "Maple")) register(name);
        address = "2001:db8::2";
        request(429, "POST", "register", createRegistration("Cedar", password));
        Assertions.assertNull(accounts.getAccounts().find("Cedar"));
        address = "2001:db8:0:1::2";
        register("Cedar");
    }

    @Test
    @DisplayName("A registration ticket is single use, address bound and rate limited")
    void testBrowserLimits() {
        Map<String, String> attempt = createRegistration("River", password);
        Assertions.assertEquals(422, api.handle("POST", "/v1/web/register", "192.0.2.15", "", false,
                JsonUtils.toJson(attempt), ORIGIN).status());
        for (int i = 0; i < 8; i++) request(422, "POST", "register", attempt);
        request(429, "POST", "register", attempt);
        for (int i = 0; i < 40; i++) request(401, "POST", "password/reset", Map.of("name", "Nobody" + i, "code", "absent"));
        request(429, "POST", "password/reset", Map.of("name", "River", "code", "absent"));
        request(401, "POST", "login", Map.of("name", "River", "password", password));
        Assertions.assertNull(accounts.getAccounts().find("River"));
    }

    @Test
    @DisplayName("Full puzzle and address tables still serve a new visitor")
    void testCapacity() {
        WebRegistrationService registrations = api.getServices().getWebsite().getRegistrations();
        for (int i = 0; i <= 20000; i++) {
            String peer = "192.0." + (i / 256) + "." + (i % 256);
            api.getServices().getWebsite().getLimiter().charge(WebAllowance.NAME_CHECK, peer);
            Assertions.assertNotNull(registrations.checkName("River", peer).challenge());
        }
    }

    @Test
    @DisplayName("IPv6 peers share website tickets and limits while audit keeps the full address")
    void testIpv6Browser() {
        address = "2001:db8::1";
        Map<String, String> ticket = createRegistration("River", password);
        address = "2001:db8::2";
        post("register", ticket);
        Assertions.assertEquals(address, storage.getSql().queryOne("SELECT client_ip FROM admin_audit WHERE action = 'WEB_REGISTER'", row -> row.getString(1)));
        for (int i = 0; i < 10; i++) {
            address = "2001:db8::" + i;
            request(401, "POST", "password/reset", Map.of("name", "River", "code", "absent"));
        }
        address = "2001:db8::99";
        request(429, "POST", "password/reset", Map.of("name", "River", "code", "absent"));
        address = "2001:db8:0:1::1";
        request(401, "POST", "password/reset", Map.of("name", "River", "code", "absent"));
    }
}
