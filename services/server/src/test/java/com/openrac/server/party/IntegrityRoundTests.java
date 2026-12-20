package com.openrac.server.party;

import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.MatchState;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.server.Session;
import com.openrac.utils.Clock;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Exercises the real membership transitions and wire challenge with a controllable vote clock.
 */

class IntegrityRoundTests {
    private static final String FAMILY = "rac3-60-1";
    private final List<Peer> peers = new ArrayList<>();

    /**
     * A client that retains the server's last challenge.
     */

    private static class Peer extends Session {
        int generation;
        int number;
        byte[] nonce;
        int errors;
        int releases;

        Peer(DiscRegion region) {
            super(new EmbeddedChannel(), "Peer", false, true, true);
            setClient(1, "local", region, 8);
            enableDataChecks();
        }

        /**
         * Decode like the client, including packet lengths.
         */

        @Override
        public void send(OutgoingPacket packet) {
            InputBuffer input = new InputBuffer(packet.toByteArray());
            int id = input.readUnsignedByte();
            if (id == Packets.ERROR.ordinal() && input.readUnsignedByte() == 18) errors++;
            if (id != 15) return;
            if (input.readUnsignedByte() == 3) {
                Assertions.assertEquals(generation, input.readInt());
                Assertions.assertEquals(number, input.readInt());
                releases++;
                return;
            }
            Assertions.assertEquals(1, input.readUnsignedByte());
            Assertions.assertTrue(input.readUnsignedByte() < 5);
            generation = input.readInt();
            number = input.readInt();
            nonce = input.readRemainingBytes();
            Assertions.assertEquals(32, nonce.length);
        }

        void reply(int common, int disc) {
            byte[] pair = new byte[32];
            pair[0] = (byte) common;
            pair[16] = (byte) disc;
            PartyController.answer(this, generation, number, pair, Clock.now());
        }
    }

    private Peer join(DiscRegion region) {
        Peer peer = new Peer(region);
        if (peers.isEmpty()) PartyController.create(peer, "", FAMILY, 1, 8);
        else PartyController.join(peer, peers.getFirst().getParty().getCode(), FAMILY, 1);
        peers.add(peer);
        return peer;
    }

    @AfterEach
    void cleanup() {
        for (Peer peer : peers.reversed()) {
            PartyController.leave(peer);
            ((EmbeddedChannel)peer.getChannel()).finishAndReleaseAll();
        }
    }

    @Test
    void mixedSingletonAndPeriodicCheck() {
        Peer a = join(DiscRegion.PAL);
        Peer b = join(DiscRegion.NTSC_U);
        PartyController.state(a, MatchState.STARTED, false);
        byte[] nonce = a.nonce;
        IntegrityRound vote = a.getParty().integrity;
        Assertions.assertFalse(vote.answer(a, a.generation - 1, 1, new byte[32], Clock.now()));
        a.reply(1, 2);
        a.reply(2, 3);
        b.reply(1, 4);
        Assertions.assertEquals(1, b.releases);
        long now = Clock.now();
        vote.poll(a.getParty(), now + 29_000);
        Assertions.assertEquals(1, a.number);
        vote.poll(a.getParty(), now + 30_000);
        Assertions.assertEquals(2, a.number);
        Assertions.assertFalse(Arrays.equals(nonce, a.nonce));
        Assertions.assertFalse(vote.answer(b, b.generation, 1, new byte[32], now + 31_000));
        a.reply(1, 0);
        Assertions.assertEquals(java.util.Set.of(b), vote.poll(a.getParty(), now + 40_000).missing());
        PartyController.state(a, MatchState.STAGING, false);
        Assertions.assertNull(a.getParty().integrity);
    }

    @Test
    void regionalMajorityRemovesOnlyOutlier() {
        Peer a = join(DiscRegion.PAL);
        Peer b = join(DiscRegion.PAL);
        Peer c = join(DiscRegion.PAL);
        PartyController.state(a, MatchState.STARTED, false);
        c.reply(5, 6);
        a.reply(5, 7);
        b.reply(5, 7);
        Assertions.assertNull(c.getParty());
        Assertions.assertEquals(1, c.errors);
        Assertions.assertEquals(0, c.releases);
        Assertions.assertEquals(1, a.releases);
        Assertions.assertSame(a.getParty(), b.getParty());
    }

    @Test
    void hostOutlierEndsWithoutElection() {
        Peer a = join(DiscRegion.PAL);
        Peer b = join(DiscRegion.NTSC_U);
        Peer c = join(DiscRegion.PAL);
        PartyController.state(a, MatchState.STARTED, false);
        a.reply(6, 1);
        b.reply(7, 2);
        c.reply(7, 1);
        for (Peer peer : peers) {
            Assertions.assertNull(peer.getParty());
            Assertions.assertEquals(1, peer.errors);
        }
    }

    @Test
    void tieAndPluralityEndMatch() {
        Peer a = join(DiscRegion.PAL);
        Peer b = join(DiscRegion.PAL);
        PartyController.state(a, MatchState.STARTED, true);
        Peer late = join(DiscRegion.PAL);
        Assertions.assertNull(late.nonce);
        a.reply(1, 3);
        b.reply(1, 3);
        a.getParty().integrity.poll(a.getParty(), Clock.now());
        Assertions.assertEquals(2, late.number);
        a.reply(1, 3);
        b.reply(2, 3);
        late.reply(3, 3);
        Assertions.assertNull(a.getParty());
    }

    @Test
    void regionalTieEndsMatch() {
        Peer a = join(DiscRegion.PAL);
        Peer b = join(DiscRegion.PAL);
        PartyController.state(a, MatchState.STARTED, false);
        a.reply(1, 1);
        b.reply(1, 2);
        Assertions.assertNull(a.getParty());
        Assertions.assertNull(b.getParty());
    }
}
