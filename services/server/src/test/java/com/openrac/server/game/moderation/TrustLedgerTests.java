package com.openrac.server.game.moderation;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.server.database.moderation.ModerationStore;
import com.openrac.server.database.moderation.TrustRecord;
import com.openrac.server.game.session.Session;

import java.nio.file.Path;
import java.util.Set;

/**
 * What the server remembers of its players, and whom Quick Match pairs because of it.
 */

@DisplayName("Trust ledger")
class TrustLedgerTests {
    @Test
    @DisplayName("Quick Match uses the first day and reviewed low trust independently")
    void testQuickMatch(@TempDir Path folder) {
        TrustLedger trust = new TrustLedger(new ModerationStore(folder));
        Session player = Players.create("Player", Players.PLAYER_KEY);
        long now = System.currentTimeMillis() / 1000;
        trust.register(Players.PLAYER_KEY, now);
        Assertions.assertTrue(trust.prefersSimilar(player, now + 86399));
        Assertions.assertFalse(trust.prefersSimilar(player, now + 86400));
        trust.recordMatch(Set.of(), Set.of("k:" + Players.PLAYER_KEY));
        Assertions.assertFalse(trust.prefersSimilar(player, now + 86400));
        trust.flush();
        Assertions.assertTrue(trust.prefersSimilar(player, now + 86400));
    }

    @Test
    @DisplayName("Staff see Players.PLAYER_KEY age and unreviewed flags across restarts")
    void testLocalRecord(@TempDir Path folder) {
        TrustLedger trust = new TrustLedger(new ModerationStore(folder));
        trust.register(Players.PLAYER_KEY, System.currentTimeMillis() / 1000 - 5 * 86400);
        int before = trust.getRecord("k:" + Players.PLAYER_KEY).getTrust().score();
        trust.flag(Players.PLAYER_KEY);
        trust.flag(Players.PLAYER_KEY);
        trust.flag("");
        trust.flush();
        TrustRecord saved = new TrustLedger(new ModerationStore(folder)).getRecord("k:" + Players.PLAYER_KEY);
        Assertions.assertEquals(5, saved.ageDays());
        Assertions.assertEquals(2, saved.flags());
        Assertions.assertEquals(before, saved.getTrust().score());
    }
}
