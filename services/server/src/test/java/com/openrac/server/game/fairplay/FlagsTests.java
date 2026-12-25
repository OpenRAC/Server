package com.openrac.server.game.fairplay;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.events.ServerEvent;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.EvidenceConstants;
import com.openrac.common.utils.Clock;
import com.openrac.server.controllers.TelemetryController;
import com.openrac.server.game.maps.MapFiles;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.relay.RelayFrame;
import com.openrac.server.game.session.Session;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

/** Real roster, game generation and telemetry. No client gets to choose the reporter. */
@DisplayName("Flags")
class FlagsTests {
    /** A participant that captures outgoing observation challenges. */

    private static final class Peer extends Session {
        int generation;
        boolean activity;

        Peer() {
            super(new EmbeddedChannel(), "Peer", false, true, true);
            getClient().setExtensions(CapabilityConstants.EXT_FAIRPLAY);
        }

        /**
         * Collects server packets for inspection.
         * @param packet Outgoing packet.
         */

        @Override
        public void send(OutgoingPacket packet) {
            InputBuffer input = new InputBuffer(packet.toByteArray());
            if (input.readUnsignedByte() == Packets.INTEGRITY.ordinal()) {
                Assertions.assertEquals(4, input.readUnsignedByte());
                generation = input.readInt();
                activity = input.size() != 0 && input.readUnsignedByte() == 1;
                Assertions.assertEquals(0, input.size());
            }
        }
    }

    private final Peer host = new Peer();
    private final Peer a = new Peer();
    private final Peer b = new Peer();
    private final Party party = new Party("ABCD12", host, "", "rac3-60-1", 8);

    private void start() {
        TelemetryController.createReport();
        host.setParty(party);
        for (Peer member : List.of(a, b)) {
            member.setParty(party);
            party.add(member);
            party.admit(member);
        }
        ByteBuffer settings = ByteBuffer.allocate(441);
        settings.put((byte) 2).putInt(1).putInt(1).putInt(-1).putInt(0);
        settings.order(ByteOrder.LITTLE_ENDIAN).putShort(397, (short) 41);
        for (int i = 0; i < 8; i++) settings.putShort(241 + i * 2, (short) (i < 3 ? i : -1));
        byte[] data = settings.array();
        Assertions.assertTrue(party.getRelay().relay(host, 0, new RelayFrame(host, data), data));
        party.setState(MatchState.STARTED, false);
    }

    @AfterEach
    void clear() {
        TelemetryController.createReport();
    }

    /** One version-one sample as written by mp_fairplay.c, without the outer opcode. */
    private InputBuffer claim(int generation, Session subject, int slot, int mask) {
        ByteBuffer data = ByteBuffer.allocate(33);
        data.putInt(generation).putInt(subject.getId()).put((byte) slot).put((byte) 51).put((byte) 0).put((byte) mask).put((byte) 1);
        data.putShort(15, (short) 96).putShort(21, (short) 1500).put(26, (byte) mask);
        return new InputBuffer(data.array());
    }

    @Test
    @DisplayName("Collusion replays and authority")
    void testCollusionReplaysAndAuthority() {
        start();
        int gen = host.generation;
        Assertions.assertNotEquals(0, gen);
        Assertions.assertEquals(gen, a.generation);
        party.getConduct().observe(a, 5, claim(gen, host, 0, 3));
        party.getConduct().observe(a, 5, claim(gen, host, 0, 3));
        party.getConduct().observe(b, 5, claim(gen, host, 0, 16));
        party.getConduct().observe(a, 5, claim(gen, b, 2, 1));
        party.getConduct().observe(host, 5, claim(gen, a, 2, 1));
        party.getConduct().observe(host, 5, claim(gen, b, 2, 64));
        party.getConduct().observe(host, 5, claim(gen, b, 2, 4));
        party.getConduct().observe(host, 5, claim(gen, host, 0, 2));
        List<ServerEvent> flags = TelemetryController.createReport().flags();
        Assertions.assertEquals(2, flags.size());
        ServerEvent first = flags.getFirst();
        Assertions.assertEquals(a.getId(), first.evidence().reporterSession());
        Assertions.assertEquals(host.getId(), first.session());
        Assertions.assertEquals("PLAYER_CLAIM", first.channel());
        Assertions.assertEquals(List.of("SPEED", "DISPLACEMENT"), first.evidence().decode().getFirst().checks());
        Assertions.assertEquals(1.5, first.evidence().decode().getFirst().x());
        Assertions.assertEquals(b.getId(), flags.getLast().session());
        Assertions.assertEquals(3, party.getMembers().size());
        Assertions.assertEquals(MatchState.STARTED, party.getState());
        party.setState(MatchState.STAGING, false);
        Assertions.assertEquals(0, host.generation);
        party.getConduct().observe(host, 5, claim(gen, a, 1, 4));
        Assertions.assertTrue(TelemetryController.createReport().flags().isEmpty());
    }

    @Test
    @DisplayName("Rooms with a custom map raise no flags")
    void testCustomMap() {
        party.getSettings().getMap().setMap(MapFiles.createMap(1, 41, "Docks", 16));
        start();
        party.getConduct().observe(a, 5, claim(host.generation, host, 0, 3));
        party.getConduct().observe(b, 5, claim(host.generation, host, 0, 16));
        Assertions.assertTrue(TelemetryController.createReport().flags().isEmpty());
    }

    @Test
    @DisplayName("Only an independent matching observation adds support")
    void testIndependentWitness() {
        start();
        host.getEvidence().getMovement().add(host.generation, new byte[]{1, 2}, Clock.now());
        party.getConduct().observe(a, 5, claim(host.generation, host, 0, 3));
        party.getConduct().observe(a, 5, claim(host.generation, host, 0, 3));
        party.getConduct().observe(b, 5, claim(host.generation, host, 0, 1));
        Assertions.assertEquals(2, TelemetryController.createReport().flags().size());
        Assertions.assertEquals(3, party.getMembers().size());
    }

    @Test
    @DisplayName("Repeated gaps of a connected host raise one flag and move no role")
    void testRepeatedGaps() {
        start();
        Flags flags = new Flags(false);
        flags.reset(42, party.getMembers());
        for (int i = 0; i < 4; i++) flags.movement(party, host, 41, 0, i * 4_000_000_000L);
        Assertions.assertEquals(1, TelemetryController.createReport().flags().size());
        Assertions.assertTrue(party.isHost(host));
    }

    @Test
    @DisplayName("Legacy client and forged source")
    void testLegacyClientAndForgedSource() {
        b.getClient().setExtensions(0);
        start();
        Assertions.assertEquals(0, b.generation);
        party.getConduct().observe(b, 5, claim(host.generation, host, 0, 1));
        party.getConduct().observe(a, 5, claim(host.generation - 1, host, 0, 1));
        party.getConduct().observe(a, 5, new InputBuffer(new byte[12]));
        party.getConduct().observe(a, 6, claim(host.generation, host, 0, 4));
        Assertions.assertTrue(TelemetryController.createReport().flags().isEmpty());
    }

    @Test
    @DisplayName("Independent gap and opt in idle")
    void testIndependentGapAndOptInIdle() {
        start();
        for (boolean enabled : List.of(false, true)) {
            Flags flags = new Flags(enabled);
            flags.reset(42, party.getMembers());
            Assertions.assertEquals(enabled, host.activity);
            for (int second = 0; second <= 130; second++) {
                long now = second * 1_000_000_000L;
                flags.movement(party, host, 41, 0, now);
                if (second % 5 == 0) flags.receive(party, host, 41, 0, Opcodes.Integrity.ACTIVITY.ordinal(),
                        new InputBuffer(new byte[]{0, 0, 0, 42, 0, 0}), now);
            }
            flags.movement(party, host, 41, 0, 134_000_000_000L);
            List<ServerEvent> events = TelemetryController.createReport().flags();
            Assertions.assertEquals(enabled ? 2 : 1, events.size());
            if (enabled) Assertions.assertEquals(EvidenceConstants.IDLE, events.getFirst().channel());
            Assertions.assertEquals(EvidenceConstants.GAP, events.getLast().channel());
            Assertions.assertEquals(4000, events.getLast().evidence().durationMs());
        }
    }
}
