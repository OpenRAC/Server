package com.openrac.server.party;

import com.openrac.net.packets.MatchState;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.server.Session;
import com.openrac.server.chat.ChatRouter;
import com.openrac.server.chat.PlayerCard;
import com.openrac.server.relay.RelayFrame;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * Exercise the console wire corpus independently of a party, then test ordered membership,
 * directed settings replays, host election and player ownership with real sessions.
 */

class Rac3RelayTests {
    private final Session host = new Session(new EmbeddedChannel(), "host", false, true, true);
    private final Session pair = new Session(new EmbeddedChannel(), "pair", false, true, true);

    /**
     * Release the embedded channels.
     */

    @AfterEach
    void finish() {
        ((EmbeddedChannel) host.getChannel()).finishAndReleaseAll();
        ((EmbeddedChannel) pair.getChannel()).finishAndReleaseAll();
    }

    @Test
    void relayCorpus() throws IOException {
        int accepted = 0;
        int total = 0;
        int seeds = 0;

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(getClass().getResourceAsStream("/rac3-relays.tsv"), StandardCharsets.US_ASCII))) {
            String line;

            while ((line = reader.readLine()) != null) {
                String[] fields = line.split("\t");
                byte[] data = HexFormat.of().parseHex(fields[2]);
                Assertions.assertEquals(fields[0].equals("1"), Rac3Message.decode(data, 8) != null, fields[1]);
                seeds++;

                for (int i = 0; i < data.length; i++) {
                    byte[] cut = Arrays.copyOf(data, i);
                    new RelayFrame(host, cut);
                    if (Rac3Message.decode(cut, 8) != null) accepted++;
                    total++;

                    for (int bit = 1; bit < 256; bit <<= 1) {
                        data[i] ^= (byte) bit;
                        if (Rac3Message.decode(data, 8) != null) accepted++;
                        data[i] ^= (byte) bit;
                        total++;
                    }
                }
            }
        }

        Assertions.assertEquals(142, seeds);
        Assertions.assertEquals(235899, total);
        Assertions.assertEquals(188008, accepted);
    }

    private Party room(int width) {
        host.setPlayers(1);
        pair.setPlayers(2);
        Party party = new Party("ABC", host, "", "rac3-60-1", width);
        party.add(pair);
        party.admit(pair);
        return party;
    }

    private byte[] snapshot(int revision) {
        ByteBuffer b = ByteBuffer.allocate(441);
        b.put((byte) 2).putInt(1).putInt(1).putInt(-1).putInt(0);
        b.putInt(437, revision);
        b.order(ByteOrder.LITTLE_ENDIAN);
        b.putShort(397, (short) 41);
        for (int i = 0; i < 8; i++) b.putShort(241 + i * 2, (short) -1);
        b.putShort(241, (short) 0).putShort(245, (short) 1).putShort(249, (short) 1);
        return b.array();
    }

    @Test
    void teamChatFollowsAcceptedSettings() {
        Party party = room(8);
        host.setParty(party);
        pair.setParty(party);
        PlayerCard card = new PlayerCard(1, "", 0, "1", "abc", false, "none", false);
        host.setCard(card);
        pair.setCard(card);
        EmbeddedChannel a = (EmbeddedChannel) host.getChannel();
        EmbeddedChannel b = (EmbeddedChannel) pair.getChannel();

        for (int revision = 1; revision <= 3; revision++) {
            byte[] gs = snapshot(revision);
            if (revision >= 2) gs[225 + 4] = 1;
            if (revision == 3) gs[225 + 8] = 1;
            Assertions.assertTrue(party.relay(host, 0, new RelayFrame(host, gs), gs));
            OutgoingPacket roster = a.readOutbound();
            Assertions.assertEquals(Packets.ROSTER.ordinal(), roster.toByteArray()[0]);
            Assertions.assertSame(roster, b.readOutbound());
            // Consume the settings broadcast before checking team delivery.
            b.readOutbound();

            ChatRouter.send(host, ChatRouter.TEAM, 1, revision, new byte[]{3}, null);
            OutgoingPacket echo = a.readOutbound();
            Assertions.assertEquals(Packets.CHAT2.ordinal(), echo.toByteArray()[0]);
            if (revision == 1) Assertions.assertSame(echo, b.readOutbound());
            else Assertions.assertNull(b.readOutbound());

            ChatRouter.send(pair, ChatRouter.TEAM, 1, revision, new byte[]{6}, null);
            if (revision == 1) Assertions.assertNotNull(a.readOutbound());
            else Assertions.assertNull(a.readOutbound());
            if (revision == 2) Assertions.assertNull(b.readOutbound());
            else Assertions.assertNotNull(b.readOutbound());
        }
    }

    @Test
    void onlyCompleteTeamsShareAConsole() {
        Party party = room(8);
        Rac3Relay guard = new Rac3Relay(party);
        Assertions.assertEquals(-1, guard.team(pair));
        Assertions.assertTrue(guard.accept(host, 0, snapshot(1)));
        Assertions.assertEquals(0, guard.team(pair));
        Assertions.assertEquals(new Party.Seat(pair.getId(), 1, 4, 0), guard.seats().get(2));

        byte[] next = snapshot(2);
        next[225 + 4] = 1;
        Assertions.assertFalse(guard.accept(pair, 0, next));
        Assertions.assertEquals(0, guard.team(pair));
        Assertions.assertTrue(guard.accept(host, 0, next));
        Assertions.assertEquals(-1, guard.team(pair));

        next = snapshot(3);
        next[225 + 4] = next[225 + 8] = 1;
        Assertions.assertTrue(guard.accept(host, 0, next));
        Assertions.assertEquals(1, guard.team(pair));
        guard.leave(pair);
        Assertions.assertEquals(-1, guard.team(pair));
        Assertions.assertEquals(1, guard.seats().size());
    }

    @Test
    void slotsAndReleases() {
        Party party = room(8);
        Rac3Relay guard = new Rac3Relay(party);
        byte[] gs = snapshot(0);
        byte[] pad = new byte[36];
        pad[0] = 10;
        pad[2] = 2;
        pad[3] = 9;
        pad[27] = 2;

        Assertions.assertFalse(guard.accept(pair, 0, pad));
        Assertions.assertFalse(guard.accept(pair, 0, gs));
        Assertions.assertTrue(guard.accept(host, 0, Arrays.copyOf(gs, 437)));
        Assertions.assertTrue(guard.accept(pair, 0, pad));
        Assertions.assertFalse(guard.accept(host, 0, pad));
        Assertions.assertTrue(guard.accept(host, 0, snapshot(2)));
        Assertions.assertFalse(guard.accept(host, 0, snapshot(1)));

        byte[] command = new byte[31];
        command[0] = 1;
        command[1] = 2;
        command[3] = 1;
        Assertions.assertFalse(guard.accept(pair, 0, command));
        command[3] = 4;
        Assertions.assertTrue(guard.accept(pair, 0, command));

        ByteBuffer player = ByteBuffer.allocate(161);
        player.put((byte) 2).putInt(65537).putInt(0).putInt(1).putInt(1);
        player.order(ByteOrder.LITTLE_ENDIAN).putInt(73, 0x10000001).putInt(101, 4);
        Assertions.assertFalse(guard.accept(host, 0, player.array()));
        Assertions.assertTrue(guard.accept(pair, 0, player.array()));
        player.putInt(101, 2);
        Assertions.assertFalse(guard.accept(pair, 0, player.array()));
        byte[] release = {3, 0, 1, 0, 1};
        Assertions.assertFalse(guard.accept(host, 0, release));
        Assertions.assertTrue(guard.accept(pair, 0, release));
        Assertions.assertFalse(guard.accept(pair, 0, release));
        guard.leave(pair);
        Assertions.assertFalse(guard.accept(pair, 0, pad));
    }

    @Test
    void splitSnapshotAndElection() {
        Party party = room(9);
        Rac3Relay guard = new Rac3Relay(party);
        byte[] wide = new byte[745];
        wide[0] = 4;
        wide[4] = 1;
        wide[744] = 3;
        Arrays.fill(wide, 453, 485, (byte) -1);
        byte[] base = snapshot(3);
        int to = pair.getId();

        Assertions.assertFalse(guard.accept(host, to, base));
        Assertions.assertTrue(guard.accept(host, to, wide));
        Assertions.assertFalse(guard.accept(host, 0, base));
        Assertions.assertTrue(guard.accept(host, to, wide));
        Assertions.assertFalse(guard.accept(host, to, snapshot(4)));
        Assertions.assertTrue(guard.accept(host, to, wide));
        Assertions.assertTrue(guard.accept(host, to, base));

        byte[] movement = new byte[36];
        movement[0] = 10;
        movement[2] = 2;
        movement[3] = 9;
        wide[744] = 4;
        Assertions.assertTrue(guard.accept(host, to, wide));
        Assertions.assertTrue(guard.accept(host, 0, movement, true));
        Assertions.assertTrue(guard.accept(host, to, snapshot(4)));
        wide[744] = 3;
        Assertions.assertTrue(guard.accept(host, to, wide));
        party.changeHost(pair);
        guard.elect();
        base[16] = 1;
        Assertions.assertFalse(guard.accept(pair, 0, base));
        Assertions.assertTrue(guard.accept(pair, 0, wide));
        Assertions.assertTrue(guard.accept(pair, 0, base));
    }

    @Test
    void mapAndUnitAuthority() {
        Party party = room(8);
        Rac3Relay guard = new Rac3Relay(party);
        Assertions.assertTrue(guard.accept(host, 0, snapshot(1)));
        party.setState(MatchState.STARTED, false);
        byte[] changed = snapshot(2);
        changed[397] = 40;
        Assertions.assertFalse(guard.accept(host, 0, changed));

        ByteBuffer unit = ByteBuffer.allocate(55).order(ByteOrder.LITTLE_ENDIAN);
        unit.put((byte) 1).put((byte) 2).put((byte) 7).putInt(52).putInt(1).putInt(0).putInt(0x12000001).putInt(0).putInt(0x109A);
        Assertions.assertFalse(guard.accept(host, 0, unit.array()));
        Assertions.assertTrue(guard.accept(pair, 0, unit.array()));
        Assertions.assertFalse(guard.accept(pair, 0, unit.array()));
        unit.putInt(3, 28).putInt(7, 0).putInt(11, 5).putInt(23, 0);
        Assertions.assertFalse(guard.accept(host, 0, Arrays.copyOf(unit.array(), 31)));
        unit.putInt(7, 1);
        Assertions.assertTrue(guard.accept(pair, 0, Arrays.copyOf(unit.array(), 31)));
        unit.putInt(3, 24).putInt(11, 2).putInt(23, 0x12000001);
        Assertions.assertFalse(guard.accept(pair, 0, Arrays.copyOf(unit.array(), 27)));
        unit.putInt(7, 0);
        Assertions.assertTrue(guard.accept(host, 0, Arrays.copyOf(unit.array(), 27)));
    }
}
