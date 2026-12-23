package com.openrac.server.party;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.MatchState;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.server.relay.RelayFrame;
import com.openrac.utils.Clock;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * Exercises the real membership transitions and wire challenge with a controllable vote clock.
 */

@DisplayName("Integrity Round Tests")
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
        int errorsAtEnd;
        String message;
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
            // Count only the data mismatch reason, not other errors.
            if (id == Packets.ERROR.ordinal() && input.readUnsignedByte() == Opcodes.Error.GAME_DATA.ordinal()) {
                errors++;
                message = input.readString();
            }
            if (id == Packets.PARTY.ordinal() && input.readUnsignedByte() == Opcodes.Party.END.ordinal()) errorsAtEnd = errors;

            // Only integrity packets carry a challenge.
            if (id != Packets.INTEGRITY.ordinal()) return;

            // Opcode 3 is the release, which repeats the last challenge ids.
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

        /**
         * Answers the last challenge with a digest pair.
         * @param common The first byte of the common digest.
         * @param disc The first byte of the disc digest.
         */

        void reply(int common, int disc) {
            byte[] pair = new byte[32];
            pair[0] = (byte) common;
            pair[16] = (byte) disc;
            PartyController.answer(this, generation, number, pair, Clock.now());
        }
    }

    /**
     * Adds a peer to the shared party, creating it for the first one.
     * @param region The peer's disc region.
     * @return The joined peer.
     */

    private Peer join(DiscRegion region) {
        Peer peer = new Peer(region);
        // The first peer creates the party and the others join it.
        if (peers.isEmpty()) PartyController.create(peer, "", FAMILY, 1, 8);
        else PartyController.join(peer, peers.getFirst().getParty().getCode(), FAMILY, 1);
        peers.add(peer);
        return peer;
    }

    /**
     * Leaves every party and closes the peers' channels.
     */

    @AfterEach
    void cleanup() {
        for (Peer peer : peers.reversed()) {
            PartyController.leave(peer);
            ((EmbeddedChannel) peer.getChannel()).finishAndReleaseAll();
        }
    }

    @Test
    @DisplayName("Only three consecutive active misses remove a member")
    void requiredReplies() {
        Peer host = join(DiscRegion.PAL);
        Peer active = join(DiscRegion.PAL);
        Peer quiet = join(DiscRegion.PAL);
        Peer loading = join(DiscRegion.PAL);
        Peer brief = join(DiscRegion.PAL);
        Peer reconnect = join(DiscRegion.PAL);
        Peer slow = join(DiscRegion.PAL);
        PartyController.state(host, MatchState.STARTED, false);
        Party party = host.getParty();
        party.integrity = new IntegrityRound(true);
        loading.setLoadingUntil(Long.MAX_VALUE);
        long now = Clock.now();
        for (int round = 0; round < 6; round++, now += 50_000) {
            PartyController.checkData(party, now);
            for (Peer peer : peers) {
                PartyController.ready(peer, now);
                if (peer != quiet) peer.touch();
            }
            host.reply(1, 1);
            brief.setLoadingUntil(now + 1_000);
            brief.setLoadingUntil(0);
            if (round == 2) active.reply(1, 1);
            if (round % 2 == 1) party.resumed(reconnect);
            PartyController.checkData(party, now + 11_000);
            slow.reply(1, 1);
            if (round < 5) Assertions.assertSame(party, active.getParty());
        }
        Assertions.assertNull(active.getParty());
        Assertions.assertEquals(1, active.errors);
        for (Peer member : List.of(host, quiet, loading, brief, reconnect, slow)) Assertions.assertSame(party, member.getParty());
    }

    @Test
    @DisplayName("Three active host misses end the match without accusing anyone of a mismatch")
    void missedHostChecks() {
        Peer host = join(DiscRegion.PAL);
        Peer peer = join(DiscRegion.PAL);
        PartyController.state(host, MatchState.STARTED, false);
        Party party = host.getParty();
        party.integrity = new IntegrityRound(true);
        long now = Clock.now();
        for (int round = 0; round < 3; round++, now += 50_000) {
            PartyController.checkData(party, now);
            PartyController.ready(host, now);
            host.touch();
            peer.reply(1, 1);
            PartyController.checkData(party, now + 11_000);
        }
        Assertions.assertNull(host.getParty());
        Assertions.assertNull(peer.getParty());
        Assertions.assertEquals(1, host.errorsAtEnd);
        Assertions.assertEquals(Constants.CHECK_REQUIRED, host.message);
        Assertions.assertEquals("MISSING", host.metrics.integrity);
        Assertions.assertEquals(0, peer.errors);
    }

    @Nested
    @DisplayName("Majority Tests")
    class MajorityTests {

        @Test
        @DisplayName("Mixed singleton and periodic check")
        public void testMixedSingletonAndPeriodicCheck() {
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
            Assertions.assertEquals(Set.of(b), vote.poll(a.getParty(), now + 40_000).missing());
            PartyController.state(a, MatchState.STAGING, false);
            Assertions.assertNull(a.getParty().integrity);
        }

        @Test
        @DisplayName("A silent host and peer stay through a deadline and can vote again")
        public void testMissingVotes() {
            Peer host = join(DiscRegion.PAL);
            Peer silent = join(DiscRegion.PAL);
            Peer peer = join(DiscRegion.PAL);
            PartyController.state(host, MatchState.STARTED, false);
            Party party = host.getParty();
            long now = Clock.now();
            for (Peer voter : peers) PartyController.ready(voter, now);
            peer.reply(1, 1);
            PartyController.checkData(party, now + 11_000);
            Assertions.assertEquals("MISSING", host.metrics.integrity);
            Assertions.assertEquals("MISSING", silent.metrics.integrity);
            for (Peer voter : peers) {
                Assertions.assertSame(party, voter.getParty());
                Assertions.assertEquals(0, voter.errors);
                Assertions.assertEquals(1, voter.releases);
            }
            PartyController.checkData(party, now + 42_000);
            for (Peer voter : peers) voter.reply(2, 2);
            Assertions.assertEquals("PASS", host.metrics.integrity);
        }

        @Test
        @DisplayName("Only the host's reliable match end retires voting before map unload")
        public void testGameOver() {
            Peer host = join(DiscRegion.PAL);
            Peer peer = join(DiscRegion.PAL);
            Party party = host.getParty();
            PartyController.state(host, MatchState.STARTED, false);
            byte[] end = new byte[108];
            end[0] = 10;
            end[2] = 2;
            end[3] = 5;
            end[4] = 1;
            end[16] = (byte) 0x82;
            party.relay(host, 0, new RelayFrame(host, end), end);
            Assertions.assertNotNull(party.integrity);
            end[1] = 0x40;
            party.relay(peer, 0, new RelayFrame(peer, end), end);
            Assertions.assertNotNull(party.integrity);
            Assertions.assertTrue(party.relay(host, 0, new RelayFrame(host, end), end));
            PartyController.state(host, MatchState.STARTED, false);
            PartyController.checkData(party, Clock.now() + 200_000);
            Assertions.assertNull(party.integrity);
            Assertions.assertEquals(1, peer.number);
            Assertions.assertEquals(0, peer.errors);
            PartyController.state(host, MatchState.STAGING, false);
            PartyController.state(host, MatchState.STARTED, false);
            Assertions.assertNotNull(party.integrity);
            PartyController.state(host, MatchState.STAGING, false);
            Assertions.assertNull(party.integrity);
        }

        @Test
        @DisplayName("A regional majority removes only the outlier")
        public void testRegionalMajorityRemovesOnlyOutlier() {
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
        @DisplayName("A host outlier ends the match without an election")
        public void testHostOutlierEndsWithoutElection() {
            Peer a = join(DiscRegion.PAL);
            Peer b = join(DiscRegion.NTSC_U);
            Peer c = join(DiscRegion.PAL);
            PartyController.state(a, MatchState.STARTED, false);
            a.reply(6, 1);
            b.reply(7, 2);
            c.reply(7, 1);
            for (Peer peer : peers) {
                Assertions.assertNull(peer.getParty());
                Assertions.assertEquals(1, peer.errorsAtEnd);
                Assertions.assertEquals(1, peer.errors);
                Assertions.assertEquals("Game data does not match.", peer.message);
            }
        }
    }

    @Nested
    @DisplayName("Tie Tests")
    class TieTests {

        @Test
        @DisplayName("A tie or a bare plurality ends the match")
        public void testTieAndPluralityEndMatch() {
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
        @DisplayName("A regional tie ends the match")
        public void testRegionalTieEndsMatch() {
            Peer a = join(DiscRegion.PAL);
            Peer b = join(DiscRegion.PAL);
            PartyController.state(a, MatchState.STARTED, false);
            a.reply(1, 1);
            b.reply(1, 2);
            Assertions.assertNull(a.getParty());
            Assertions.assertNull(b.getParty());
        }
    }
}
