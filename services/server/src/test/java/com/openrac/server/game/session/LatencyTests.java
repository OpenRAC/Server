package com.openrac.server.game.session;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Checks that a round trip is measured once per nonce, and forgotten when old.
 */

@DisplayName("Latency Tests")
class LatencyTests {
    @Test
    @DisplayName("Nonce is single use")
    void testNonce() {
        Latency latency = new Latency();
        long nonce = latency.challenge(50);
        latency.echo(nonce + 1, 51);
        Assertions.assertEquals(-1, latency.getSample(51));
        latency.echo(nonce, 77);
        latency.echo(nonce, 99);
        Assertions.assertEquals(27, latency.getSample(100));
        Assertions.assertEquals(-1, latency.getSample(16_000));
    }
}
