package com.openrac.server.party;

import com.openrac.net.packets.MatchState;
import com.openrac.server.Session;
import com.openrac.utils.logger.Log;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/**
 * Up Your Arsenal's authoritative settings slots and publishers. Owned by one party and used
 * under its relay lock. Session identity survives a roster reorder and prevents reuse of a
 * departed client's objects. An elected host inherits the shared settings object.
 */

final class Rac3Relay {
    private final Party party;
    private final Session[] slots;
    private final int[] players;
    private final int[] teams;
    private int settings;
    private long revision;
    private int map;
    private int mode;
    private boolean started;
    private boolean individual;

    /** Zero disables markers while settings are absent or deathmatch is individual. */
    int pingMap() {
        return individual ? 0 : map;
    }

    boolean individual() {
        return individual;
    }
    private int generation;
    private int scores = -1;
    private int wideTarget;
    private Rac3Message wide;

    Rac3Relay(Party party) {
        this.party = party;
        slots = new Session[party.getSize()];
        players = new int[slots.length];
        teams = new int[slots.length];
        Arrays.fill(teams, -1);
    }

    List<Party.Seat> seats() {
        List<Party.Seat> seats = new ArrayList<>();
        int[] local = new int[slots.length];
        for (int slot = 0; slot < slots.length; slot++) {
            Session member = slots[slot];
            if (member != null) seats.add(new Party.Seat(member.getId(), local[party.getSlot(member)]++, slot, teams[slot]));
        }
        return List.copyOf(seats);
    }

    int team(Session member) {
        int count = 0;
        int team = -1;
        for (int slot = 0; slot < slots.length; slot++) {
            if (slots[slot] != member) continue;
            if (teams[slot] < 0 || team != -1 && team != teams[slot]) return -1;
            team = teams[slot];
            count++;
        }
        return count == member.getPlayers() ? team : -1;
    }

    void leave(Session member) {
        for (int slot = 0; slot < slots.length; slot++) {
            if (slots[slot] != member) continue;

            slots[slot] = null;
            teams[slot] = -1;
            players[slot] = 0;
        }

        wide = null;
        scores = -1;
    }

    void elect() {
        wide = null;
        scores = -1;
        revision = 0;
    }

    void staging() {
        generation++;
        started = false;
        wide = null;
        scores = -1;
        Arrays.fill(players, 0);
    }

    private Session client(int index) {
        for (Session member : party.getMembers()) if (party.getSlot(member) == index && !member.isAway()) return member;

        return null;
    }

    private Session holder(int index) {
        for (Session member : party.getMembers()) if (party.getSlot(member) == index) return member;

        return null;
    }

    private Session recipient(int target) {
        for (Session member : party.getMembers()) if (member.getId() == target) return member;

        return null;
    }

    private boolean owns(Session sender, int ordinal) {
        for (Session slot : slots) if (slot == sender && ordinal-- == 0) return true;

        return false;
    }

    /** Earlier recipients require consecutive TCP relays for these pairs. */
    boolean pendingPair() {
        return scores >= 0 || wide != null;
    }

    boolean accept(Session sender, int target, byte[] data) {
        return accept(sender, target, data, false);
    }

    boolean accept(Session sender, int target, byte[] data, boolean movement) {
        // A frame nobody receives changes no game: the creation snapshot of a host still alone
        // carries an unset map, and a send can name a member who has just left.
        boolean ok = check(sender, target, data, movement) || party.getSlot(sender) >= 0 && target != sender.getId() && !party.reaches(sender, target);

        // The bytes let a refusal be told from legitimate traffic the rules miss.
        if (!ok && Log.isVerbose()) Log.verbose("Relay refused party=" + party.getCode() + " session=" + sender.getId()
                + " client=" + party.getSlot(sender) + " host=" + (sender == party.getHost()) + " target=" + target
                + " map=" + map + " state=" + party.getState() + " data=" + HexFormat.of().formatHex(data, 0, Math.min(data.length, data.length > 0 && data[0] != 1 && data[0] != 10 ? 768 : 64)));

        return ok;
    }

    private boolean check(Session sender, int target, byte[] data, boolean movement) {
        int index = party.getSlot(sender);
        boolean host = sender == party.getHost();
        Rac3Message m = Rac3Message.decode(data, slots.length);
        Rac3Message companion = wide;
        int endTarget = scores;

        // Movement can cross the two TCP halves of a wide publication.
        if (host && !movement) {
            scores = -1;
            wide = null;
        }

        if (index < 0 || sender.isAway() || m == null || target == sender.getId()) return false;

        return switch (m.kind()) {
            case 1 -> application(m, sender, index, host, target, endTarget);
            case 2 -> m.network(12) == index && (m.size() == 160 ? player(m, sender, index)
                    : host && settings(m, companion, target));
            case 3 -> release(m.network(0), sender);
            case 4 -> {
                if (!host || slots.length <= 8) yield false;

                wide = m;
                wideTarget = target;
                yield true;
            }
            case 5 -> {
                if (!host || m.u(0) != slots.length || party.getState() != MatchState.STARTED) yield false;

                scores = target;
                yield true;
            }
            case 6 -> host && roster(m);
            case 7 -> !host && target == party.getHost().getId() && owns(sender, m.u(1)) && party.getState() == MatchState.STAGING;
            case 8 -> true;
            case 9 -> m.size() == 0 || host;
            default -> false;
        };
    }

    private boolean application(Rac3Message m, Session sender, int index, boolean host, int target, int endTarget) {
        int channel = m.u(1);

        if (channel < 16 && channel != 5 && map == 0) return false;

        return switch (channel) {
            case 0, 10 -> slots[m.u(2)] == sender;
            case 4 -> slots[m.u(4)] == sender;
            case 5 -> m.u(14) == 0x80 || m.u(14) == 0x81 || host && (m.u(14) != 0x82 || slots.length <= 8 || target == endTarget);
            case 7 -> m.word(6) == index && unit(m);
            case 9 -> owns(sender, m.u(25) >> 1 & 1);
            case 11 -> map == 41 || map == 42 || map == 45 || map == 51 || map == 52 || map == 55;
            case 12 -> (m.word(2) >> 10 & 7) == (index & 7);
            case 14 -> slots[m.u(4) & 15] == sender;
            case 16 -> m.word(2) == sender.getPlayers();
            case 17 -> {
                int state = m.u(8);
                if (state >= 2 && state <= 4) yield host && target != 0 && recipient(target) != null && m.word(2) < recipient(target).getPlayers();

                yield owns(sender, m.word(2)) && target == party.getHost().getId()
                        && (state != 8 || started || party.getState() == MatchState.STARTED);
            }
            case 18 -> host && target != 0;
            case 19 -> !host && target == party.getHost().getId();
            default -> true;
        };
    }

    /**
     * The sender, its client index in the header and the UID's creator nibble are already one
     * client for a create or group. Every other op comes from whichever console believes it
     * should send it: any console destroys a unit it sees die or leave the map, an attack
     * message hands a Shock Droid to its target's console, and a handoff or claim takes effect
     * only when it falls due on each console. No relay-side owner can follow that.
     */
    private boolean unit(Rac3Message m) {
        int op = m.word(10);
        int arg = m.word(22);
        boolean group = map == 41 || map == 42 || map == 44 || map == 51 || map == 52 || map == 54;

        if (op == 3) return group;
        if (op != 0) return true;

        return !(arg == 0x109D && !group || map >= 46 && map <= 49 && arg != 0x109F);
    }

    private boolean roster(Rac3Message m) {
        if (m.u(1) != slots.length && !(m.u(1) == 8 && slots.length < 8)) return false;

        int tail = 3 + m.u(2) * 30;

        for (int i = 0; i < m.u(2); i++) {
            int tag = m.u(3 + i * 30);
            Session member = client(tag & 127);

            if (member == null || tag >> 7 >= member.getPlayers()) return false;
            if (m.size() > tail && m.word(tail + 8 * i) != member.getId()) return false;
        }

        return true;
    }

    private boolean settings(Rac3Message m, Rac3Message extra, int target) {
        int id = m.network(0);
        long next = m.size() == 436 ? 0 : Integer.toUnsignedLong(m.network(436));

        if (settings != 0 && settings != id || revision != 0 && next <= revision) return false;
        for (int player : players) if (player == id) return false;
        if (slots.length > 8 && (extra == null || target != wideTarget || extra.network(0) != id
                || next != (extra.size() == 740 ? 0 : Integer.toUnsignedLong(extra.network(740))))) return false;

        int level = m.half(396);
        int game = m.word(400);
        boolean locked = party.getState() == MatchState.STARTED && map != 0;

        if (locked && (map != level || mode != game)) return false;

        Session[] roster = new Session[slots.length];
        int[] count = new int[slots.length];
        int[] sides = new int[slots.length];
        Arrays.fill(sides, -1);

        for (int slot = 0; slot < Math.max(8, slots.length); slot++) {
            Rac3Message source = slot < 8 ? m : extra;
            int at = slot < 8 ? 16 : 4;
            int stride = slot < 8 ? 8 : 16;
            int i = slot < 8 ? slot : slot - 8;
            int client = source.half(at + 28 * stride + 2 * i);

            if (client == 65535) continue;
            if (client >= slots.length || slot >= slots.length) return false;

            Session member = holder(client);

            // An inherited snapshot still names the host that has just left. Its slot is empty.
            if (member == null) {
                if (locked && slots[slot] != null) return false;

                continue;
            }
            if (++count[client] > member.getPlayers() || locked && slots[slot] != null && slots[slot] != member) return false;
            if (source.half(at + 30 * stride + 2 * i) > 8 || source.half(at + 24 * stride + 2 * i) >= 22
                    || source.half(at + 26 * stride + 2 * i) >= 24 || !source.terminated(at + 16 * i, 16)
                    || !source.terminated(at + 16 * stride + 8 * i, 5)) return false;

            // Settings + 0xD0 is the team array. Deathmatch without +0x19D is individual.
            int side = source.half(at + 26 * stride + 2 * i);
            if ((game != 2 || m.u(16 + 0x19D) != 0) && side < (game == 2 ? 8 : 2)) sides[slot] = side;
            roster[slot] = member;
        }

        boolean solo = game == 2 && m.u(16 + 0x19D) == 0;
        boolean changed = individual != solo;
        individual = solo;
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] == roster[i] && teams[i] == sides[i]) continue;
            if (slots[i] != roster[i]) players[i] = 0;

            slots[i] = roster[i];
            teams[i] = sides[i];
            changed = true;
            Log.debug("Roster party=" + party.getCode() + " session=" + (slots[i] == null ? 0 : slots[i].getId())
                    + " slot=" + i + " team=" + sides[i]);
        }
        changed |= map != level;
        revision = next;
        if (settings == 0) objectLog("create", party.getHost(), id, -1);
        settings = id;
        map = level;
        mode = game;
        started = m.half(256) >= 7;
        if (changed) party.publishRoster();
        return true;
    }

    private boolean player(Rac3Message m, Session sender, int index) {
        int slot = m.word(100);
        int id = m.network(0);

        if (slots[slot] != sender || id == settings || id >>> 16 != index || m.word(72) >>> 24 != index << 4) return false;
        if (players[slot] == id) return true;
        if (players[slot] != 0) return false;

        for (int other : players) if (other == id) return false;

        players[slot] = id;
        objectLog("create", sender, id, slot);
        return true;
    }

    private boolean release(int id, Session sender) {
        if (settings == id && sender == party.getHost()) {
            objectLog("destroy", sender, id, -1);
            settings = map = 0;
            revision = 0;
            Arrays.fill(slots, null);
            Arrays.fill(teams, -1);
            party.publishRoster();
            staging();
            return true;
        }

        for (int i = 0; i < slots.length; i++) {
            if (players[i] != id || slots[i] != sender) continue;

            players[i] = 0;
            objectLog("destroy", sender, id, i);
            return true;
        }

        return false;
    }

    private void objectLog(String event, Session sender, int id, int slot) {
        if (Log.isVerbose()) Log.verbose("Relay object " + event + " party=" + party.getCode() + " generation=" + generation
                + " session=" + sender.getId() + " client=" + party.getSlot(sender) + " slot=" + slot + " id=" + id);
    }
}
