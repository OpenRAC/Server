package com.openrac.api.service.history;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.StaffTestBase;
import com.openrac.api.TestApi;
import com.openrac.api.system.constants.TelemetryConstants;
import com.openrac.common.utils.auth.TestKeys;

import java.util.List;

/**
 * What stays of each poll, and for how long.
 */

@DisplayName("Telemetry")
class TelemetryServiceTests extends StaffTestBase {
    @Test
    @DisplayName("Matches and rollups survive a room ending, and a restarted API stores no event twice")
    void testHistory() throws Exception {
        connect();
        hub.closeRoom();
        api.poll();
        String match = getItem("matches?game=rac3-60-1&map=44&mode=2", 0).get("id").getAsString();
        Assertions.assertEquals("FAILED", get("matches/" + match).get("integrity").getAsString());

        int before = count("SELECT count(*) FROM telemetry_events");
        new TestApi(storage, TestKeys.create(), hub, clock).poll();
        Assertions.assertEquals(3, hub.getLastCursor());
        Assertions.assertEquals(before, count("SELECT count(*) FROM telemetry_events"));

        long later = System.currentTimeMillis() + 92 * TelemetryConstants.DAY;
        new TelemetryService(storage, api.getServices().getHistoryServices().getTrust(), 1).rollUp(sql, later);
        for (String table : List.of("telemetry_minute", "telemetry_hour", "telemetry_events", "player_activity"))
            Assertions.assertEquals(0, count("SELECT count(*) FROM " + table), table);

        Assertions.assertTrue(count("SELECT count(*) FROM admin_audit") > 0);
    }

    @Test
    @DisplayName("A retention outside its bounds stops the service instead of deleting history")
    void testRetentionBounds() {
        TrustService trust = api.getServices().getHistoryServices().getTrust();
        for (int days : new int[]{0, -1, TelemetryConstants.MAX_RETENTION_DAYS + 1})
            Assertions.assertThrows(IllegalArgumentException.class, () -> new TelemetryService(storage, trust, days));
    }
}
