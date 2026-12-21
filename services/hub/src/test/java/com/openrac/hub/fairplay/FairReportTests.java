package com.openrac.hub.fairplay;

import com.openrac.fairplay.Evidence;
import com.openrac.hub.admin.AdminController;
import com.openrac.hub.servers.GameServer;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.out.AdminPacket;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.BufferUnderflowException;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** The region and hub may be upgraded independently. */
@DisplayName("Fair Report")
class FairReportTests {
    private final EmbeddedChannel channel = new EmbeddedChannel();
    private final GameServer server = new GameServer(55, channel, "US", "Test", "", 1, 0, 0);

    private Admin.Report roundTrip(Object body) {
        AdminPacket.send(channel, Admin.Op.REPORT, body);
        channel.runPendingTasks();
        AdminPacket packet = channel.readOutbound();
        InputBuffer payload = new InputBuffer(packet.toByteArray());
        payload.readUnsignedByte();
        Assertions.assertEquals(Admin.Op.REPORT, AdminPacket.opcode(payload));
        return new AdminPacket.Reader().read(payload, Admin.Report.class, Admin.REPORT_BYTES);
    }

    private Admin.Report report(Admin.Event event) {
        return new Admin.Report(5, 0, false, List.of(), List.of(), List.of(), List.of(event));
    }

    @Test
    @DisplayName("Optional list and attribution survive compression")
    void testOptionalListAndAttributionSurviveCompression() {
        Admin.Report legacy = roundTrip(Map.of("uptime", 1, "rooms", List.of(), "sessions", List.of(), "events", List.of()));
        Assertions.assertTrue(legacy.flags().isEmpty());
        AdminController.accept(server, legacy);
        byte[] sample = new byte[20];
        sample[13] = 8;
        Evidence evidence = new Evidence(1, 0, 45, 1, 7, 9, 8, 0, Base64.getEncoder().encodeToString(sample));
        Admin.Event event = new Admin.Event(Admin.Kind.SUSPICIOUS, "ABC123", 5, 6, "AMMO", Evidence.CLAIM, 1, 0, 1, null, evidence);
        Admin.Report observed = roundTrip(report(event));
        Assertions.assertEquals(event, observed.flags().getFirst());
        AdminController.accept(server, observed);
        Assertions.assertThrows(BufferUnderflowException.class, () -> AdminController.accept(server,
                new Admin.Report(1, 0, false, List.of(), List.of(), List.of(event))));
        Assertions.assertThrows(BufferUnderflowException.class, () -> AdminController.accept(server,
                new Admin.Report(1, 0, false, List.of(), List.of(), List.of(), Collections.nCopies(65, event))));
    }

    @Test
    @DisplayName("Claims cannot be relabelled as server observations")
    void testClaimsCannotBeRelabelledAsServerObservations() {
        Evidence forged = new Evidence(1, 0, 45, 1, 7, 9, 8, 4000, "");
        Admin.Event gap = new Admin.Event(Admin.Kind.SUSPICIOUS, "ABC123", 5, 6, "TRAFFIC_GAP", Evidence.GAP, 1, 0, 1, null, forged);
        Assertions.assertThrows(BufferUnderflowException.class, () -> AdminController.accept(server, report(gap)));
        Admin.Event fake = new Admin.Event(Admin.Kind.INTEGRITY, "ABC123", 5, 6, "AMMO", Evidence.CLAIM, 1, 1, 1);
        Assertions.assertThrows(BufferUnderflowException.class, () -> AdminController.accept(server,
                new Admin.Report(1, 0, false, List.of(), List.of(), List.of(fake))));
    }
}
