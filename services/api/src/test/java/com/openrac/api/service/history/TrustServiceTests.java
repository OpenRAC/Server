package com.openrac.api.service.history;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.SilentHub;
import com.openrac.api.StaffTestBase;
import com.openrac.common.net.packets.model.policy.TrustScores;
import com.openrac.common.net.packets.model.servers.NetworkSnapshot;
import com.openrac.common.net.packets.model.servers.ServerSnapshot;
import com.openrac.common.system.constants.AdminConstants;

import java.util.List;
import java.util.Map;

/**
 * Which players a server may let into rooms for trusted players.
 */

@DisplayName("Trust")
class TrustServiceTests extends StaffTestBase {
    private static final int THRESHOLD = 50;
    private final long now = System.currentTimeMillis();

    @BeforeEach
    void prepare() {
        connect();
    }

    @Test
    @DisplayName("Only live accounts of that server with a fresh qualifying score count")
    void testScores() {
        TrustScores scores = publish(SilentHub.BOOT, true);
        Assertions.assertTrue(scores.permits(PLAYER, THRESHOLD, now));
        Assertions.assertFalse(scores.permits(PLAYER, THRESHOLD + 1, now));
        Assertions.assertFalse(scores.permits(PLAYER, 0, now));
        Assertions.assertFalse(scores.permits(OPERATOR, 1, now));
        Assertions.assertFalse(scores.permits(PLAYER, THRESHOLD, scores.expires()));
    }

    @Test
    @DisplayName("A confirmed claim costs the score until the hub restarts")
    void testConfirmedClaim() {
        post("fairplay/flags/" + recordClaim(1, 3, 3) + "/review", Map.of("verdict", "CONFIRMED", "reason", "Verified"));
        Assertions.assertFalse(publish(SilentHub.BOOT, true).permits(PLAYER, THRESHOLD, now));
        Assertions.assertTrue(publish("next", true).permits(PLAYER, THRESHOLD, now));
    }

    @Test
    @DisplayName("A community server learns nothing")
    void testCommunityServer() {
        Assertions.assertNull(publish(SilentHub.BOOT, false));
    }

    /**
     * Sends the scores to a hub that keeps them.
     * @param boot The hub's run.
     * @param official Whether the hub verified the server.
     * @return What the server heard, null for nothing.
     */

    private TrustScores publish(String boot, boolean official) {
        SilentHub receiver = new SilentHub();
        ServerSnapshot server = hub.snapshot(0).servers().getFirst();
        ServerSnapshot listed = new ServerSnapshot(server.id(), server.name(), server.region(), server.host(), server.port(), server.version(),
                server.capabilities() | AdminConstants.TRUST_SCORES, official, server.players(), server.rooms(), server.lastReport(), server.report());
        new TrustService(receiver).publish(sql, new NetworkSnapshot(boot, List.of(listed), List.of(), List.of()), now);
        return receiver.getLastCommand() == null ? null : receiver.getLastCommand().scores();
    }
}
