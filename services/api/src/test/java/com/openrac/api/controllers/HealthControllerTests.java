package com.openrac.api.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.TransportTestBase;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * What the service tells monitoring about itself.
 */

@DisplayName("Health")
class HealthControllerTests extends TransportTestBase {
    @Test
    @DisplayName("Anyone may read the health and the version")
    void testPublicReads() {
        Assertions.assertEquals("MEMORY", get("health").get("db").getAsString());
        Assertions.assertTrue(get("version").has("api"));
    }

    @Test
    @DisplayName("Private metrics require opt-in and count each committed event once")
    void testMetrics() {
        exchange(404, "/metrics", null);
        try (ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor()) {
            api.getServices().getNetworkServices().getMetrics().setEnabled(true);
            api.getServices().getNetworkServices().getTraffic().start(executor, null, true);
            api.poll();
            api.poll();

            String metrics = exchange(200, "/metrics", null);
            Assertions.assertTrue(metrics.contains("openrac_players 1\n"));
            Assertions.assertTrue(metrics.contains("openrac_games 1\n"));
            Assertions.assertTrue(metrics.contains("openrac_drops_total 5\n"));
            Assertions.assertTrue(metrics.contains("openrac_flags_total 1\n"));
            Assertions.assertFalse(metrics.contains(PEER));
            api.getServices().getNetworkServices().getTraffic().stop();
        }
    }
}
