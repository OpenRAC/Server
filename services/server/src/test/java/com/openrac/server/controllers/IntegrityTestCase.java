package com.openrac.server.controllers;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.utils.Clock;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;

import java.util.ArrayList;
import java.util.List;

/**
 * Peers of one party whose game data a test answers for.
 */

abstract class IntegrityTestCase {
    private static final String FAMILY = "rac3-60-1";
    protected static final String ARENA = "rac4-60-1";

    protected final List<Peer> peers = new ArrayList<>();

    /**
     * A client that retains the server's last challenge.
     */

    protected static class Peer extends Session {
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

    protected Peer join(DiscRegion region) {
        return join(region, FAMILY);
    }

    /**
     * @param region The peer's disc region.
     * @param family The game family of the party.
     * @return The joined peer.
     */

    protected Peer join(DiscRegion region, String family) {
        Peer peer = new Peer(region);

        // Each game keeps to its own rooms.
        if (family.equals(ARENA)) peer.getClient().play("rac4-online-1");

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
}
