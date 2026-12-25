package com.openrac.server.game.moderation;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.server.database.moderation.AuditEntry;
import com.openrac.server.database.moderation.ModerationStore;
import com.openrac.server.database.moderation.ReportCase;
import com.openrac.server.database.moderation.ReportSource;
import com.openrac.server.game.session.Session;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * One case per game and player, and what a review does to trust.
 */

@DisplayName("Local report queue")
class LocalReportQueueTests {
    @Test
    @DisplayName("One case per game and reviewed trust")
    void testOneCasePerGameAndReviewedTrust(@TempDir Path folder) {
        ModerationStore store = new ModerationStore(folder);
        TrustLedger trust = new TrustLedger(store);
        LocalReportQueue queue = new LocalReportQueue(store, trust);

        Assertions.assertTrue(trust.isQuickOnly(Players.PLAYER_KEY));
        for (int i = 0; i < 3; ++i) trust.recordMatch(Set.of("k:" + Players.PLAYER_KEY), Set.of());
        trust.flush();
        trust.flush();
        Assertions.assertEquals(3, trust.getRecord("k:" + Players.PLAYER_KEY).matches());
        Assertions.assertFalse(trust.isQuickOnly(Players.PLAYER_KEY));
        Session actor = Players.create("Head", Players.OWNER_KEY);
        AuditEntry audit = AuditLog.createEntry(actor, "REVIEW", Players.PLAYER_KEY, 0, "Dismissed");
        int before = trust.getRecord("k:" + Players.PLAYER_KEY).getTrust().score();
        for (int i = 0; i < 3; ++i) {
            ReportCase report = new ReportCase(0, "party" + i, "k:" + Players.PLAYER_KEY, "k:" + Players.DEVICE, "A", "B", 1, "",
                    System.currentTimeMillis(), List.of(), "", new ReportSource(1, 2, 0, 255), List.of(), false);
            Assertions.assertTrue(queue.submit(report, 0, null));
            Assertions.assertFalse(queue.submit(report, 0, null));
            Assertions.assertTrue(queue.review(audit, 0, queue.getPending().getFirst().id(), false));
        }
        Assertions.assertTrue(trust.getRecord("k:" + Players.PLAYER_KEY).getTrust().score() < before);
        Assertions.assertTrue(new SanctionRules(store, Players.OWNER_KEY, "").getActive().isEmpty());
    }
}
