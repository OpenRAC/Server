package com.openrac.api.controllers;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;

/**
 * Finished matches and the integrity of their rounds.
 */

@DisplayName("Matches")
class MatchControllerTests extends StaffTestBase {
    private static final String METRIC = "analytics/integrity_failures?bucket=minute";

    @Test
    @DisplayName("Historical silence stays on the timeline without becoming a failure")
    void testMissingIntegrity() {
        connect();
        hub.closeRoom();
        api.poll();
        long flag = sql.queryOne("SELECT id FROM telemetry_events WHERE event_type = 'INTEGRITY'", row -> row.getLong(1));
        JsonObject summary = getItem(METRIC, 0);
        Assertions.assertEquals("ALL", summary.get("group").getAsString());
        Assertions.assertEquals(1, summary.get("value").getAsInt());

        // Simulate pre-upgrade flags and rollups without changing the total bucket.
        sql.update("UPDATE telemetry_events SET reason = 'MISSING' WHERE id = ?", flag);
        sql.update("UPDATE telemetry_minute SET label = 'MISSING' WHERE metric = 'integrity_failures' AND dimension = 'reason'");
        JsonObject match = getItem("matches", 0);
        Assertions.assertEquals("UNKNOWN", match.get("integrity").getAsString());
        Assertions.assertEquals("MISSING", match.getAsJsonArray("integrityRounds").get(0).getAsJsonObject().get("reason").getAsString());
        Assertions.assertEquals(0, countItems("fairplay/flags?source=SERVER_INTEGRITY"));
        request(404, "GET", "fairplay/flags/" + flag + "/evidence", null);
        Assertions.assertEquals(0, countItems(METRIC));
        Assertions.assertEquals(0, countItems(METRIC + "&group=reason"));

        sql.update("UPDATE telemetry_events SET reason = 'PASS' WHERE id = ?", flag);
        Assertions.assertEquals("PASS", getItem("matches", 0).get("integrity").getAsString());
    }
}
