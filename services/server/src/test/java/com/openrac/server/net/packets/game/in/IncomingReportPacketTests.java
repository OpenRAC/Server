package com.openrac.server.net.packets.game.in;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.utils.Clock;
import com.openrac.server.controllers.HostController;
import com.openrac.server.controllers.MembershipController;
import com.openrac.server.controllers.PartyController;
import com.openrac.server.game.moderation.Players;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.relay.RelayFrame;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.packets.game.out.ReportDetailPacket;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.Base64;

/**
 * Reports and the samples behind them, as the game sends them.
 */

@DisplayName("Report packet")
class IncomingReportPacketTests {
    @Test
    @DisplayName("State evidence")
    void testStateEvidence(@TempDir Path folder) {
        ServerModeration store = new ServerModeration(folder, Players.OWNER_KEY, "");
        IncomingReportPacket packet = new IncomingReportPacket(store);
        Session host = Players.create("Host", Players.OWNER_KEY), player = Players.create("Other", Players.PLAYER_KEY);
        try {
            PartyController.create(host, "", "rac3-60-1", 1, 8);
            Party room = host.getParty();
            MembershipController.join(player, room.getCode(), "rac3-60-1", 1);
            ByteBuffer settings = ByteBuffer.allocate(441);
            settings.put((byte)2).putInt(1).putInt(1).putInt(-1).putInt(0);
            settings.order(ByteOrder.LITTLE_ENDIAN).putShort(397, (short)41);
            for (int i = 0; i < 8; i++) settings.putShort(241 + i * 2, (short)(i < 2 ? i : -1));
            byte[] data = settings.array();
            Assertions.assertTrue(room.getRelay().relay(host, 0, new RelayFrame(host, data), data));
            HostController.setState(host, MatchState.STARTED, false);
            int gen = room.getRelay().getMovement().getGeneration();
            Assertions.assertNotEquals(0, gen);
            player.getEvidence().getMovement().add(gen, data, Clock.now());

            // Altered health cannot match the first observation.
            byte[] sample = new byte[20];
            sample[13] = 16;
            OutputBuffer seal = new OutputBuffer();
            seal.writeInt(gen);
            seal.writeInt(player.getId());
            seal.writeUnsignedByte(1);
            seal.writeBytes(sample);
            IncomingReportPacket.sealSample(host, new InputBuffer(seal.toByteArray()));
            OutputBuffer report = new OutputBuffer();
            report.writeInt(player.getId());
            report.writeUnsignedByte(0);
            report.writeUnsignedByte(0);
            report.writeString("Watch health");
            report.writeUnsignedByte(0);
            report.writeInt(gen);
            report.writeUnsignedByte(1);
            report.writeUnsignedByte(2);
            byte[] altered = sample.clone();
            altered[0] = 4;
            altered[8] = 10;
            report.writeBytes(altered);
            report.writeBytes(sample);
            Assertions.assertTrue(packet.submit(host, new InputBuffer(report.toByteArray())));
            Assertions.assertFalse(packet.submit(host, new InputBuffer(report.toByteArray())));
            Assertions.assertArrayEquals(sample, Base64.getDecoder().decode(store.getPendingReports().getFirst().states()));
            Assertions.assertEquals(1, store.getPendingReports().getFirst().traffic().size());
            InputBuffer proof = new InputBuffer(new ReportDetailPacket(store.getPendingReports().getFirst()).toByteArray());
            Assertions.assertEquals(Packets.GAME_ADMIN.ordinal(), proof.readUnsignedByte());
            Assertions.assertEquals(10, proof.readUnsignedByte());
            Assertions.assertEquals(store.getPendingReports().getFirst().id(), proof.readInt());
            Assertions.assertEquals(host.getId(), proof.readInt());
            Assertions.assertEquals(player.getId(), proof.readInt());
            Assertions.assertEquals(gen, proof.readInt());
            Assertions.assertEquals(1, proof.readUnsignedByte());
            Assertions.assertEquals(1, proof.readUnsignedByte());
            Assertions.assertTrue(proof.readUnsignedShort() <= 2000);
            Assertions.assertEquals(0, proof.readUnsignedByte());
            Assertions.assertEquals(1, proof.readUnsignedByte());
            Assertions.assertArrayEquals(sample, proof.readRemainingBytes());
            Assertions.assertFalse(player.getEvidence().getMovement().isActive(gen, Clock.now() + 120001));
        } finally {
            MembershipController.leave(player);
            MembershipController.leave(host);
        }
    }

    @Test
    @DisplayName("Only another player of the party can be blamed for a refused message")
    void testRelayFlag() {
        Session creator = Players.create("Host", Players.OWNER_KEY);
        Session target = Players.create("Guest", Players.PLAYER_KEY);

        try {
            PartyController.create(creator, "", "rac3-60-1", 1, 4);
            MembershipController.join(target, creator.getParty().getCode(), "rac3-60-1", 1);
            OutputBuffer dropped = new OutputBuffer();
            dropped.writeInt(target.getId());
            dropped.writeUnsignedByte(7);
            Assertions.assertTrue(IncomingReportPacket.flagRelay(creator, new InputBuffer(dropped.toByteArray())));
            Assertions.assertFalse(IncomingReportPacket.flagRelay(target, new InputBuffer(dropped.toByteArray())));
            Assertions.assertThrows(BufferUnderflowException.class, () -> IncomingReportPacket.flagRelay(creator, new InputBuffer(new byte[4])));
        } finally {
            MembershipController.leave(target);
            MembershipController.leave(creator);
        }
    }
}
