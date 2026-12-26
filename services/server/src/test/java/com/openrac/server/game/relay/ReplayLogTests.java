package com.openrac.server.game.relay;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.common.net.packets.model.relay.RoomChannel;
import com.openrac.common.utils.Clock;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.campaign.CampaignChannel;
import com.openrac.server.game.rac4.ArenaRoom;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.RelayConstants;

import java.util.List;

/**
 * Checks what is kept for a connection that breaks, and how much of it.
 */

@DisplayName("Replay Log Tests")
class ReplayLogTests {
    private final Session sender = new Session(new EmbeddedChannel(), "Ratchet", true, true, true);
    private final ReplayLog log = new ReplayLog(new Session(new EmbeddedChannel(), "Clank", true, true, true));

    @Test
    @DisplayName("Every packet is counted, and only what still matters later is kept")
    void testLasting() {
        RelayFrame shot = new RelayFrame(sender, RelayPayloads.createRoom(RoomChannel.WEAPON_FIRE, 1));
        RelayFrame movement = new RelayFrame(sender, RelayPayloads.createMovement(0, 2));
        RelayFrame unit = new RelayFrame(sender, RelayPayloads.createRoom(RoomChannel.UNIT_MESSAGE, 3));
        RelayFrame request = new RelayFrame(sender, new byte[] {(byte) RelayKind.REPLAY.ordinal()});

        for (RelayFrame frame : List.of(unit, shot, movement, unit, request)) log.addSent(frame);

        log.addMissed(shot);
        log.addMissed(unit);

        Assertions.assertEquals(List.of(unit, request, unit), log.take(3, Clock.now()));

        // The next packet is the fourth again.
        log.addSent(shot);
        log.addSent(request);

        Assertions.assertEquals(List.of(request), log.take(4, Clock.now()));
        Assertions.assertEquals(List.of(), log.take(4, Clock.now()));
    }

    @Test
    @DisplayName("Each game's channels say what still matters later")
    void testArena() {
        Session gladiator = new Session(new EmbeddedChannel(), "Ratchet", true, true, true);

        gladiator.getClient().play("rac4-online-1");

        // Up Your Arsenal's number for talking.
        RelayFrame join = new RelayFrame(gladiator, ArenaRoom.createPacket(com.openrac.common.net.packets.model.rac4.RoomChannel.ROOM_JOIN_REQUEST.ordinal(), 88).array());
        RelayFrame talk = new RelayFrame(gladiator, ArenaRoom.createPacket(com.openrac.common.net.packets.model.rac4.RoomChannel.TALKING_FLAG.ordinal(), 4).array());
        RelayFrame shot = new RelayFrame(gladiator, ArenaRoom.createPacket(com.openrac.common.net.packets.model.rac4.RoomChannel.WEAPON_FIRE.ordinal(), 40).array());
        RelayFrame old = new RelayFrame(sender, RelayPayloads.createRoom(RoomChannel.TALKING_FLAG, 4));

        for (RelayFrame frame : List.of(join, talk, shot, old)) log.addMissed(frame);

        Assertions.assertEquals(List.of(join), log.take(0, Clock.now()));
        Assertions.assertEquals("ROOM_JOIN_REQUEST", join.getChannelName());
    }

    @Test
    @DisplayName("Of a campaign only what the games agreed on still matters later")
    void testCampaign() {
        Session gladiator = new Session(new EmbeddedChannel(), "Ratchet", true, true, true);

        gladiator.getClient().play("rac4-online-1");

        RelayFrame control = new RelayFrame(gladiator, CampaignChannel.CONTROL.wrap(new byte[30]));

        log.addMissed(new RelayFrame(gladiator, CampaignChannel.INPUT.wrap(new byte[20])));
        log.addMissed(control);
        log.addMissed(new RelayFrame(gladiator, CampaignChannel.STATE.wrap(new byte[40])));

        Assertions.assertEquals(List.of(control), log.take(0, Clock.now()));
    }

    /**
     * Fills one room and measures its replay history.
     * @param players The number of players on each console.
     */

    private void checkRoom(int players) {
        Session session = new Session(new EmbeddedChannel(), "Clank", true, true, true);
        Party party = new Party("ABC", session, "", "rac3-60-1", 24);
        ReplayLog own = new ReplayLog(session);
        RelayFrame event = new RelayFrame(sender, RelayPayloads.createRoom(RoomChannel.UNIT_MESSAGE, 1));
        int size = RelayConstants.REPLAY_FRAME_BYTES + event.getLength();

        session.setParty(party);
        for (int i = 1; i < 24 / players; i++) party.add(new Session(new EmbeddedChannel(), "Qwark", true, true, true));
        for (Session member : party.getMembers()) member.getClient().setPlayers(players);

        Assertions.assertEquals(24, party.getPlayers());
        for (int i = 0; i < 10_000; i++) own.addMissed(event);

        Assertions.assertEquals(24 * RelayConstants.REPLAY_PLAYER_BYTES / size, own.take(0, Clock.now()).size());
    }

    /**
     * Checks how much of the past survives a broken connection.
     */

    @Nested
    @DisplayName("Replay limits")
    class LimitTests {
        @Test
        @DisplayName("A quiet connection forgets old events even without newer frames")
        void testQuiet() {
            RelayFrame unit = new RelayFrame(sender, RelayPayloads.createRoom(RoomChannel.UNIT_MESSAGE, 3));

            log.addSent(unit);
            log.addMissed(unit);
            Assertions.assertTrue(log.take(0, Clock.now() + RelayConstants.REPLAY_MILLIS + 1).isEmpty());
        }

        @Test
        @DisplayName("Tiny frames count for more than their payload, and the newest stay")
        void testLimit() {
            int limit = RelayConstants.REPLAY_LEAST_PLAYERS * RelayConstants.REPLAY_PLAYER_BYTES / (RelayConstants.REPLAY_FRAME_BYTES + 1);
            RelayFrame old = new RelayFrame(sender, new byte[] {(byte) RelayKind.REPLAY.ordinal()});
            RelayFrame last = new RelayFrame(sender, new byte[] {(byte) RelayKind.REPLAY.ordinal()});

            for (int i = 0; i < 3 * limit; i++) log.addSent(old);

            log.addSent(last);

            List<RelayFrame> kept = log.take(0, Clock.now());

            Assertions.assertEquals(limit, kept.size());
            Assertions.assertSame(last, kept.getLast());
        }

        @Test
        @DisplayName("A full room's events are kept for as long as those of eight")
        void testRoom() {
            checkRoom(1);
        }

        @Test
        @DisplayName("A second local player gets the same replay allowance")
        void testSplitScreen() {
            checkRoom(2);
        }
    }
}
