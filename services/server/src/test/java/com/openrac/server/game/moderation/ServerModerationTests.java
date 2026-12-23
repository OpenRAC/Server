package com.openrac.server.game.moderation;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.server.controllers.MembershipController;
import com.openrac.server.controllers.PartyController;
import com.openrac.server.database.moderation.ReportCase;
import com.openrac.server.game.session.Session;

import java.nio.file.Path;

/**
 * A server's own review queue, kept on disk.
 */

@DisplayName("Server moderation")
class ServerModerationTests {
    @Test
    @DisplayName("Host outliers leave a pending review on the key without applying a sanction")
    void testHostReview(@TempDir Path directory) {
        Session host = Players.create("Host", Players.PLAYER_KEY);
        try {
            PartyController.create(host, "", "rac3-60-1", 1, 4);
            ServerModeration moderation = new ServerModeration(directory, Players.OWNER_KEY, "");
            moderation.flagHost(host);
            moderation.flagHost(host);
            ServerModeration saved = new ServerModeration(directory, Players.OWNER_KEY, "");
            Assertions.assertEquals(1, saved.getPendingReports().size());
            ReportCase flag = saved.getPendingReports().getFirst();
            Assertions.assertEquals("k:" + Players.PLAYER_KEY, flag.to());
            Assertions.assertEquals("Server", flag.reporter());
            Assertions.assertEquals(host.getId(), flag.source().subject());
            Assertions.assertTrue(saved.getRules().findMatching(0, Players.PLAYER_KEY, Players.DEVICE, "Host", null, host.getId()).isEmpty());
        } finally {
            MembershipController.leave(host);
        }
    }
}
