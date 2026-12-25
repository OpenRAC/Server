package com.openrac.server.controllers;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.utils.Clock;
import com.openrac.server.game.integrity.IntegrityRound;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.relay.RelayFrame;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.IntegrityConstants;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * Exercises the real membership transitions and wire challenge with a controllable vote clock.
 */

@DisplayName("Integrity Controller Tests")
class IntegrityControllerTests {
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
            getClient().describe(1, "local", region, 8);
            getClient().enableDataChecks();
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
            // The end of the match may only follow its reason.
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
            IntegrityController.answer(this, generation, number, pair, Clock.now());
        }
    }

    /**
     * Adds a peer to the shared party, creating it for the first one.
     * @param region The peer's disc region.
     * @return The joined peer.
     */

    private Peer join(DiscRegion region) {
        return join(region, FAMILY);
    }

    /**
     * @param region The peer's disc region.
     * @param family The game family of the party.
     * @return The joined peer.
     */

    private Peer join(DiscRegion region, String family) {
        Peer peer = new Peer(region);
        // The first peer creates the party and the others join it.
        if (peers.isEmpty()) PartyController.create(peer, "", family, 1, 8);
        else MembershipController.join(peer, peers.getFirst().getParty().getCode(), family, 1);
        peers.add(peer);
        return peer;
    }

    /**
     * Leaves every party and closes the peers' channels.
     */

    @AfterEach
    void cleanup() {
        for (Peer peer : peers.reversed()) {
            MembershipController.leave(peer);
            ((EmbeddedChannel) peer.getChannel()).finishAndReleaseAll();
        }
    }

    @Test
    @DisplayName("Only three consecutive active misses remove a member")
    void testRequiredReplies() {
        Peer host = join(DiscRegion.PAL);
        Peer active = join(DiscRegion.PAL);
        Peer quiet = join(DiscRegion.PAL);
        Peer loading = join(DiscRegion.PAL);
        Peer brief = join(DiscRegion.PAL);
        Peer reconnect = join(DiscRegion.PAL);
        Peer slow = join(DiscRegion.PAL);
        HostController.setState(host, MatchState.STARTED, false);
        Party party = host.getParty();
        party.getMatch().setIntegrity(new IntegrityRound(true));
        loading.getPresence().setLoadingUntil(Long.MAX_VALUE);
        long now = Clock.now();
        for (int round = 0; round < 6; round++, now += 50_000) {
            IntegrityController.check(party, now);
            for (Peer peer : peers) {
                IntegrityController.ready(peer, now);
                // A peer that sends nothing else may be loading unannounced.
                if (peer != quiet) peer.getPresence().touch();
            }
            host.reply(1, 1);
            brief.getPresence().setLoadingUntil(now + 1_000);
            brief.getPresence().setLoadingUntil(0);
            // One answer starts the count of misses over.
            if (round == 2) active.reply(1, 1);
            // So does coming back from a drop.
            if (round % 2 == 1) party.resume(reconnect);
            IntegrityController.check(party, now + 11_000);
            slow.reply(1, 1);
            // The last round is the third miss in a row.
            if (round < 5) Assertions.assertSame(party, active.getParty());
        }
        Assertions.assertNull(active.getParty());
        Assertions.assertEquals(1, active.errors);
        for (Peer member : List.of(host, quiet, loading, brief, reconnect, slow)) Assertions.assertSame(party, member.getParty());
    }

    @Test
    @DisplayName("Three active host misses end the match without accusing anyone of a mismatch")
    void testMissedHostChecks() {
        Peer host = join(DiscRegion.PAL);
        Peer peer = join(DiscRegion.PAL);
        HostController.setState(host, MatchState.STARTED, false);
        Party party = host.getParty();
        party.getMatch().setIntegrity(new IntegrityRound(true));
        long now = Clock.now();
        for (int round = 0; round < 3; round++, now += 50_000) {
            IntegrityController.check(party, now);
            IntegrityController.ready(host, now);
            host.getPresence().touch();
            peer.reply(1, 1);
            IntegrityController.check(party, now + 11_000);
        }
        Assertions.assertNull(host.getParty());
        Assertions.assertNull(peer.getParty());
        Assertions.assertEquals(1, host.errorsAtEnd);
        Assertions.assertEquals(IntegrityConstants.CHECK_REQUIRED, host.message);
        Assertions.assertEquals("MISSING", host.getMetrics().getIntegrity());
        Assertions.assertEquals(0, peer.errors);
    }

    @Test
    @DisplayName("Without enforcement a mismatch and a tie remove nobody")
    void testReportOnly() {
        // The outlier hosts, which would otherwise end the match.
        for (int[] shared : new int[][]{{6, 7, 7}, {6, 7, 8}}) {
            Peer host = join(DiscRegion.PAL);
            Peer second = join(DiscRegion.PAL);
            Peer third = join(DiscRegion.PAL);
            HostController.setState(host, MatchState.STARTED, false);
            Party party = host.getParty();
            IntegrityRound vote = party.getMatch().getIntegrity();
            for (int i = 0; i < 3; i++) {
                byte[] pair = new byte[32];
                pair[0] = (byte) shared[i];
                Peer peer = peers.get(i);
                Assertions.assertTrue(vote.answer(peer, peer.generation, peer.number, pair, Clock.now()));
            }
            IntegrityController.check(party, Clock.now(), false);
            for (Peer peer : List.of(host, second, third)) {
                Assertions.assertSame(party, peer.getParty());
                Assertions.assertEquals(0, peer.errors);
                Assertions.assertEquals(1, peer.releases);
            }
            cleanup();
            peers.clear();
        }
    }

    @Nested
    @DisplayName("Majority Tests")
    class MajorityTests {

        @Test
        @DisplayName("Mixed singleton and periodic check")
        void testMixedSingletonAndPeriodicCheck() {
            Peer host = join(DiscRegion.PAL);
            Peer second = join(DiscRegion.NTSC_U);
            HostController.setState(host, MatchState.STARTED, false);
            byte[] nonce = host.nonce;
            IntegrityRound vote = host.getParty().getMatch().getIntegrity();
            Assertions.assertFalse(vote.answer(host, host.generation - 1, 1, new byte[32], Clock.now()));
            host.reply(1, 2);
            host.reply(2, 3);
            second.reply(1, 4);
            Assertions.assertEquals(1, second.releases);
            long now = Clock.now();
            vote.poll(host.getParty(), now + 29_000);
            Assertions.assertEquals(1, host.number);
            vote.poll(host.getParty(), now + 30_000);
            Assertions.assertEquals(2, host.number);
            Assertions.assertFalse(Arrays.equals(nonce, host.nonce));
            Assertions.assertFalse(vote.answer(second, second.generation, 1, new byte[32], now + 31_000));
            host.reply(1, 0);
            Assertions.assertEquals(Set.of(second), vote.poll(host.getParty(), now + 40_000).missing());
            HostController.setState(host, MatchState.STAGING, false);
            Assertions.assertNull(host.getParty().getMatch().getIntegrity());
        }

        @Test
        @DisplayName("A silent host and peer stay through a deadline and can vote again")
        void testMissingVotes() {
            Peer host = join(DiscRegion.PAL);
            Peer silent = join(DiscRegion.PAL);
            Peer peer = join(DiscRegion.PAL);
            HostController.setState(host, MatchState.STARTED, false);
            Party party = host.getParty();
            long now = Clock.now();
            for (Peer voter : peers) IntegrityController.ready(voter, now);
            peer.reply(1, 1);
            IntegrityController.check(party, now + 11_000);
            Assertions.assertEquals("MISSING", host.getMetrics().getIntegrity());
            Assertions.assertEquals("MISSING", silent.getMetrics().getIntegrity());
            for (Peer voter : peers) {
                Assertions.assertSame(party, voter.getParty());
                Assertions.assertEquals(0, voter.errors);
                Assertions.assertEquals(1, voter.releases);
            }
            IntegrityController.check(party, now + 42_000);
            for (Peer voter : peers) voter.reply(2, 2);
            Assertions.assertEquals("PASS", host.getMetrics().getIntegrity());
        }

        @Test
        @DisplayName("Only the host's reliable match end retires voting before map unload")
        void testGameOver() {
            Peer host = join(DiscRegion.PAL);
            Peer peer = join(DiscRegion.PAL);
            Party party = host.getParty();
            HostController.setState(host, MatchState.STARTED, false);
            byte[] end = new byte[108];
            end[0] = 10;
            end[2] = 2;
            end[3] = 5;
            end[4] = 1;
            end[16] = (byte) 0x82;
            party.getRelay().relay(host, 0, new RelayFrame(host, end), end);
            Assertions.assertNotNull(party.getMatch().getIntegrity());
            end[1] = 0x40;
            party.getRelay().relay(peer, 0, new RelayFrame(peer, end), end);
            Assertions.assertNotNull(party.getMatch().getIntegrity());
            Assertions.assertTrue(party.getRelay().relay(host, 0, new RelayFrame(host, end), end));
            HostController.setState(host, MatchState.STARTED, false);
            IntegrityController.check(party, Clock.now() + 200_000);
            Assertions.assertNull(party.getMatch().getIntegrity());
            Assertions.assertEquals(1, peer.number);
            Assertions.assertEquals(0, peer.errors);
            HostController.setState(host, MatchState.STAGING, false);
            HostController.setState(host, MatchState.STARTED, false);
            Assertions.assertNotNull(party.getMatch().getIntegrity());
            HostController.setState(host, MatchState.STAGING, false);
            Assertions.assertNull(party.getMatch().getIntegrity());
        }

        @Test
        @DisplayName("A regional majority removes only the outlier")
        void testRegionalMajorityRemovesOnlyOutlier() {
            Peer host = join(DiscRegion.PAL);
            Peer second = join(DiscRegion.PAL);
            Peer third = join(DiscRegion.PAL);
            HostController.setState(host, MatchState.STARTED, false);
            third.reply(5, 6);
            host.reply(5, 7);
            second.reply(5, 7);
            Assertions.assertNull(third.getParty());
            Assertions.assertEquals(1, third.errors);
            Assertions.assertEquals(0, third.releases);
            Assertions.assertEquals(1, host.releases);
            Assertions.assertSame(host.getParty(), second.getParty());
        }

        @Test
        @DisplayName("Both discs of Deadlocked share a room, and each is checked against its own")
        void testDeadlockedDiscs() {
            Peer host = join(DiscRegion.PAL, "rac4-60-1");

            for (int i = 0; i < 2; i++) join(DiscRegion.PAL, "rac4-60-1");
            for (int i = 0; i < 3; i++) join(DiscRegion.NTSC_U, "rac4-60-1");

            HostController.setState(host, MatchState.STARTED, false);
            peers.get(5).reply(5, 9);

            for (Peer peer : peers.subList(0, 5)) peer.reply(5, peer.getClient().getRegion() == DiscRegion.PAL ? 7 : 8);

            Assertions.assertNull(peers.get(5).getParty());
            Assertions.assertEquals(1, peers.get(5).errors);

            for (Peer peer : peers.subList(0, 5)) Assertions.assertSame(host.getParty(), peer.getParty());
        }

        @Test
        @DisplayName("A host outlier ends the match without an election")
        void testHostOutlierEndsWithoutElection() {
            Peer host = join(DiscRegion.PAL);
            Peer second = join(DiscRegion.NTSC_U);
            Peer third = join(DiscRegion.PAL);
            HostController.setState(host, MatchState.STARTED, false);
            host.reply(6, 1);
            second.reply(7, 2);
            third.reply(7, 1);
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
        void testTieAndPluralityEndMatch() {
            Peer host = join(DiscRegion.PAL);
            Peer second = join(DiscRegion.PAL);
            HostController.setState(host, MatchState.STARTED, true);
            Peer late = join(DiscRegion.PAL);
            Assertions.assertNull(late.nonce);
            host.reply(1, 3);
            second.reply(1, 3);
            host.getParty().getMatch().getIntegrity().poll(host.getParty(), Clock.now());
            Assertions.assertEquals(2, late.number);
            host.reply(1, 3);
            second.reply(2, 3);
            late.reply(3, 3);
            Assertions.assertNull(host.getParty());
        }

        @Test
        @DisplayName("A regional tie ends the match")
        void testRegionalTieEndsMatch() {
            Peer host = join(DiscRegion.PAL);
            Peer second = join(DiscRegion.PAL);
            HostController.setState(host, MatchState.STARTED, false);
            host.reply(1, 1);
            second.reply(1, 2);
            Assertions.assertNull(host.getParty());
            Assertions.assertNull(second.getParty());
        }
    }
}
