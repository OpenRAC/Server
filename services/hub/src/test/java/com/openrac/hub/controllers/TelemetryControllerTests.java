package com.openrac.hub.controllers;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.model.fairplay.Evidence;
import com.openrac.common.net.codec.AdminMessageReader;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.admin.AdminOpcode;
import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.common.net.packets.model.events.ServerEvent;
import com.openrac.common.net.packets.model.servers.ServerReport;
import com.openrac.common.net.packets.out.AdminPacket;
import com.openrac.common.system.constants.AdminConstants;
import com.openrac.common.system.constants.EvidenceConstants;
import com.openrac.hub.model.GameServer;

import java.nio.BufferUnderflowException;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Reads the reports of regions, which may be older or newer than the hub.
 */

public class TelemetryControllerTests {
    private final EmbeddedChannel channel = new EmbeddedChannel();
    private final GameServer server = new GameServer(55, channel, "US", "Test", "", 1, 0, 0);

    /**
     * Sends a report over the link and reads it, compressed as it is on the wire.
     * @param body The report, or what an older region sends for one.
     * @return What the hub reads.
     */

    private ServerReport exchange(Object body) {
        AdminPacket.send(channel, AdminOpcode.REPORT, body);
        channel.runPendingTasks();

        AdminPacket packet = channel.readOutbound();
        InputBuffer payload = new InputBuffer(packet.toByteArray());

        payload.readUnsignedByte();

        Assertions.assertEquals(AdminOpcode.REPORT, AdminOpcode.read(payload));

        return new AdminMessageReader().read(payload, ServerReport.class, AdminConstants.REPORT_BYTES);
    }

    /**
     * @param event A suspicion.
     * @return A report with only that.
     */

    private static ServerReport createReport(ServerEvent event) {
        return new ServerReport(5, 0, false, List.of(), List.of(), List.of(), List.of(event));
    }

    /**
     * @param report A report the hub must refuse.
     */

    private void refuse(ServerReport report) {
        Assertions.assertThrows(BufferUnderflowException.class, () -> TelemetryController.accept(server, report));
    }

    @Nested
    @DisplayName("Suspicion Tests")
    class SuspicionTests {

        @Test
        @DisplayName("Optional list and attribution survive compression")
        public void testAttribution() {
            ServerReport legacy = exchange(Map.of("uptime", 1, "rooms", List.of(), "sessions", List.of(), "events", List.of()));

            Assertions.assertTrue(legacy.flags().isEmpty());

            TelemetryController.accept(server, legacy);

            byte[] sample = new byte[20];

            sample[13] = 8;

            Evidence evidence = new Evidence(1, 0, 45, 1, 7, 9, 8, 0, Base64.getEncoder().encodeToString(sample));
            ServerEvent event = new ServerEvent(EventKind.SUSPICIOUS, "ABC123", 5, 6, "AMMO", EvidenceConstants.CLAIM, 1, 0, 1, null, evidence);
            ServerReport observed = exchange(createReport(event));

            Assertions.assertEquals(event, observed.flags().getFirst());

            TelemetryController.accept(server, observed);
            refuse(new ServerReport(1, 0, false, List.of(), List.of(), List.of(event)));
            refuse(new ServerReport(1, 0, false, List.of(), List.of(), List.of(), Collections.nCopies(65, event)));
        }

        @Test
        @DisplayName("Claims cannot be relabelled as server observations")
        public void testRelabelled() {
            Evidence forged = new Evidence(1, 0, 45, 1, 7, 9, 8, 4000, "");

            refuse(createReport(new ServerEvent(EventKind.SUSPICIOUS, "ABC123", 5, 6, "TRAFFIC_GAP", EvidenceConstants.GAP, 1, 0, 1, null, forged)));

            ServerEvent fake = new ServerEvent(EventKind.INTEGRITY, "ABC123", 5, 6, "AMMO", EvidenceConstants.CLAIM, 1, 1, 1);

            refuse(new ServerReport(1, 0, false, List.of(), List.of(), List.of(fake)));
        }
    }
}
