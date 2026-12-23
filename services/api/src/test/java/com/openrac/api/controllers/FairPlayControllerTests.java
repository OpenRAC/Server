package com.openrac.api.controllers;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.SilentHub;
import com.openrac.api.StaffTestBase;
import com.openrac.api.model.auth.Role;
import com.openrac.common.net.packets.model.servers.NetworkSnapshot;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Suspicions about players, and what staff decide about them.
 */

@DisplayName("Fair play")
class FairPlayControllerTests extends StaffTestBase {
    private static final Map<String, String> REJECTION = Map.of("verdict", "FALSE", "reason", "Verified scripted placement");
    private static final Map<String, String> CONFIRMATION = Map.of("verdict", "CONFIRMED", "reason", "Checked the replay");

    @BeforeEach
    void prepare() {
        connect();
    }

    @Test
    @DisplayName("Review is authorized, single use and audited")
    void testReview() {
        long id = recordClaim(1, 3, 3);
        String flag = "fairplay/flags/" + id;
        JsonObject detail = get(flag + "/evidence");
        Assertions.assertEquals(0.5, detail.get("weight").getAsDouble());
        Assertions.assertEquals(2, detail.getAsJsonArray("checks").size());
        Assertions.assertEquals(1, detail.getAsJsonArray("samples").size());
        Assertions.assertEquals(id, getItem("fairplay/events?type=SUSPICIOUS", 0).get("id").getAsLong());

        setRole(Role.VIEWER);
        request(403, "POST", flag + "/review", REJECTION);
        setRole(Role.ADMIN);
        request(422, "POST", flag + "/review", Map.of("verdict", "BAN", "reason", "invalid"));
        post(flag + "/review", REJECTION);
        request(409, "POST", flag + "/review", REJECTION);
        Assertions.assertEquals("FALSE", get(flag + "/evidence").get("verdict").getAsString());
        Assertions.assertEquals(1, count("SELECT COUNT(*) FROM admin_audit WHERE action = 'FAIRPLAY_REVIEW' AND result = 'OK'"));
    }

    @Test
    @DisplayName("Reputation stays on the reporting server, and nobody reviews its own report")
    void testReputation() {
        String first = "fairplay/flags/" + recordClaim(1, 3, 3);
        post(first + "/review", REJECTION);
        String next = "fairplay/flags/" + recordClaim(1, 4, 3);
        Assertions.assertEquals(0.4, get(next + "/evidence").get("weight").getAsDouble());
        post(next + "/review", CONFIRMATION);

        JsonObject elsewhere = get("fairplay/flags/" + recordClaim(2, 5, 3) + "/evidence");
        Assertions.assertEquals(0.5, elsewhere.get("weight").getAsDouble());
        Assertions.assertEquals(0, elsewhere.getAsJsonObject("trust").get("confirmed").getAsInt());
        Assertions.assertEquals(1, get(first + "/evidence").getAsJsonObject("trust").get("confirmed").getAsInt());

        request(403, "POST", "fairplay/flags/" + recordClaim(1, 6, OPERATOR) + "/review", REJECTION);
        Assertions.assertEquals(0, countItems("bans"));
    }

    @Test
    @DisplayName("Evidence is deleted with the history")
    void testRetention() {
        String flag = "fairplay/flags/" + recordClaim(1, 3, 3);
        long later = System.currentTimeMillis() + Duration.ofDays(91).toMillis();
        api.getServices().getHistoryServices().getTelemetry().record(new NetworkSnapshot(SilentHub.BOOT, List.of(), List.of(), List.of()), later);
        request(404, "GET", flag + "/evidence", null);
    }

    @Test
    @DisplayName("A region mismatch has a round, no claimant and no player verdict")
    void testIntegrityEvidence() {
        String flag = "fairplay/flags/" + getItem("fairplay/flags?source=SERVER_INTEGRITY", 0).get("id").getAsLong();
        JsonObject detail = get(flag + "/evidence");
        Assertions.assertEquals(1, detail.get("round").getAsInt());
        Assertions.assertFalse(detail.has("reporter"));
        Assertions.assertEquals("OBSERVED", detail.get("verdict").getAsString());

        request(404, "POST", flag + "/review", Map.of("verdict", "FALSE", "reason", "Not a claim"));
        request(422, "GET", "fairplay/flags?source=unknown", null);
        request(422, "GET", "fairplay/flags?limit=101", null);
        request(404, "GET", "fairplay/flags/9999/evidence", null);
    }
}
