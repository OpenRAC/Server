package com.openrac.server.party;

import com.openrac.net.packets.MatchState;
import com.openrac.server.Session;
import com.openrac.server.results.Observation;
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
    private int rules;
    private int limit;
    private Rac3Message extraScores;
    private boolean started;
    private boolean individual;
    private int generation;
    private int scores = -1;
    private int wideTarget;
    private Rac3Message wide;

    /**
     * Creates the relay for a party, with every slot empty.
     *
     * @param party The party this relay serves.
     */

    Rac3Relay(Party party) {
        this.party = party;
        slots = new Session[party.getSize()];
        players = new int[slots.length];
        teams = new int[slots.length];
        Arrays.fill(teams, -1);
    }

    /**
     * Forgets everything a departed member held, including a pending wide publication.
     *
     * @param member The member who left.
     */

    void leave(Session member) {
        for (int slot = 0; slot < slots.length; slot++) {
            // Only the slots of the departed member are cleared.
            if (slots[slot] != member) continue;

            slots[slot] = null;
            teams[slot] = -1;
            players[slot] = 0;
        }

        wide = null;
        scores = -1;
    }

    /**
     * Resets the publication state after a new host is elected. The new host's settings must start a fresh revision.
     */

    void elect() {
        wide = null;
        scores = -1;
        revision = 0;
    }

    /**
     * Starts a new staging generation and forgets the players of the last match.
     */

    void staging() {
        generation++;
        started = false;
        wide = null;
        scores = -1;
        Arrays.fill(players, 0);
    }

    /**
     * Judges one send from a member. A send that reaches nobody is accepted unchecked, because the
     * creation snapshot of a host still alone carries an unset map and a send can name a member who has just left.
     * Refused sends are logged with their bytes at verbose level.
     *
     * @param sender The member who sent it.
     * @param target The session id it is addressed to, or zero for everyone.
     * @param data The raw send.
     * @return True when the send may be relayed.
     */

    boolean accept(Session sender, int target, byte[] data) {
        return accept(sender, target, data, false);
    }

    /**
     * Judges one send, and says whether it is movement traffic.
     *
     * @param sender The member who sent it.
     * @param target The session id it is addressed to, or zero for everyone.
     * @param data The raw send.
     * @param movement True for movement, which can arrive between the halves of a wide publication.
     * @return True when the send may be relayed.
     */

    boolean accept(Session sender, int target, byte[] data, boolean movement) {
        // A frame nobody receives cannot change any game.
        boolean ok = check(sender, target, data, movement) || party.getSlot(sender) >= 0 && target != sender.getId() && !party.reaches(sender, target);

        // Dump the bytes to tell refusals from missed legitimate traffic.
        if (!ok && Log.isVerbose()) Log.verbose("Relay refused party=" + party.getCode() + " session=" + sender.getId()
                + " client=" + party.getSlot(sender) + " host=" + (sender == party.getHost()) + " target=" + target
                + " map=" + map + " state=" + party.getState() + " data=" + HexFormat.of().formatHex(data, 0, Math.min(data.length, data.length > 0 && data[0] != 1 && data[0] != 10 ? 768 : 64)) + ".");

        return ok;
    }

    /**
     * Applies the rules for one kind of send and updates the relay state it implies.
     *
     * @param sender The member who sent it.
     * @param target The session id it is addressed to, or zero for everyone.
     * @param data The raw send.
     * @param movement True for movement traffic.
     * @return True when the send follows the rules.
     */

    private boolean check(Session sender, int target, byte[] data, boolean movement) {
        int index = party.getSlot(sender);
        boolean host = sender == party.getHost();
        Rac3Message m = Rac3Message.decode(data, slots.length);
        Rac3Message companion = wide;
        int endTarget = scores;
        Rac3Message extra = extraScores;

        // Movement can cross the two TCP halves of a wide publication.
        if (host && !movement) {
            scores = -1;
            extraScores = null;
            wide = null;
        }

        // Senders need a slot, must be present, and cannot self-target.
        if (index < 0 || sender.isAway() || m == null || target == sender.getId()) return false;

        return switch (m.kind()) {
            // Application sends are judged per channel.
            case 1 -> {
                boolean accepted = application(m, sender, index, host, target, endTarget);
                /* func_L39_00670C50 broadcasts reliably. A unicast or an unreliable typed frame cannot certify a finish. */
                if (accepted && host && target == 0 && m.u(1) == 5 && m.u(14) == 0x82 && m.u(2) >= 1 && m.u(2) <= 5
                        && (data[0] == 1 || (data[1] & 0x40) != 0)) {
                    party.stopVoting("MATCH_END");
                    // Signed results need a witness to the actual broadcast.
                    if (party.match() != null && party.reaches(sender, target))
                        party.match().corroborate(Observation.retail(m.body(), slots.length > 8 ? extra.body() : null));
                }
                yield accepted;
            }
            // A client creates its own objects, but only the host makes settings.
            case 2 -> m.network(12) == index && (m.size() == 160 ? player(m, sender, index)
                    : host && settings(m, companion, target));
            // Anyone may release, release() checks who owns the object.
            case 3 -> release(m.network(0), sender);
            // The second half of wide settings comes only from the host.
            case 4 -> {
                // Only the host sends this, and only wide parties.
                if (!host || slots.length <= 8) yield false;

                wide = m;
                wideTarget = target;
                yield true;
            }
            // Final scores come only from the host.
            case 5 -> {
                // Only the host sends scores, for the whole party, mid-match.
                if (!host || m.u(0) != slots.length || party.getState() != MatchState.STARTED) yield false;

                scores = target;
                extraScores = m;
                yield true;
            }
            // Only the host publishes the roster.
            case 6 -> host && roster(m);
            // A member requests staging changes from the host for its own players.
            case 7 -> !host && target == party.getHost().getId() && owns(sender, m.u(1)) && party.getState() == MatchState.STAGING;
            // An empty send needs no checking.
            case 8 -> true;
            // Only the host may send a non-empty one.
            case 9 -> m.size() == 0 || host;
            default -> false;
        };
    }

    /**
     * Applies the per channel rules of an application send.
     *
     * @param m The decoded send.
     * @param sender The member who sent it.
     * @param index The sender's client index.
     * @param host True when the sender is the host.
     * @param target The session id it is addressed to, or zero for everyone.
     * @param endTarget The recipient of the last scores send.
     * @return True when the send follows the rules.
     */

    private boolean application(Rac3Message m, Session sender, int index, boolean host, int target, int endTarget) {
        int channel = m.u(1);

        // Gameplay traffic is refused until settings name a map.
        if (channel < 16 && channel != 5 && map == 0) return false;

        return switch (channel) {
            // Only the owner of the client in byte 2 sends.
            case 0, 10 -> slots[m.u(2)] == sender;
            // Only the console that owns the client in byte 4 reports it.
            case 4 -> slots[m.u(4)] == sender;
            // Codes 0x80 and 0x81 come from anyone, the rest from the host.
            case 5 -> m.u(14) == 0x80 || m.u(14) == 0x81 || host && (m.u(14) != 0x82 || slots.length <= 8 || target == endTarget);
            // Unit messages name the sender's client and follow the unit rules.
            case 7 -> m.word(6) == index && unit(m);
            // Only the owning console sends for one of its players.
            case 9 -> owns(sender, m.u(25) >> 1 & 1);
            // Only these maps use channel 11.
            case 11 -> map == 41 || map == 42 || map == 45 || map == 51 || map == 52 || map == 55;
            // The sender's client index must match the bits in word 2.
            case 12 -> (m.word(2) >> 10 & 7) == (index & 7);
            // Only the owner of the client in byte 4's low nibble sends.
            case 14 -> slots[m.u(4) & 15] == sender;
            // A player count must match what the sender registered.
            case 16 -> m.word(2) == sender.getPlayers();
            // Slot states go host to recipient, or player to host.
            case 17 -> {
                int state = m.u(8);

                // States 2 to 4 go from the host to a recipient's player.
                if (state >= 2 && state <= 4) yield host && target != 0 && recipient(target) != null && m.word(2) < recipient(target).getPlayers();

                // Other states go to the host, state 8 only once started.
                yield owns(sender, m.word(2)) && target == party.getHost().getId()
                        && (state != 8 || started || party.getState() == MatchState.STARTED);
            }
            // Only the host addresses one recipient.
            case 18 -> host && target != 0;
            // A member sends it to the host alone.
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
     *
     * @param m The decoded unit message.
     * @return True when the map allows this op.
     */

    private boolean unit(Rac3Message m) {
        int op = m.word(10);
        int arg = m.word(22);
        boolean group = map == 41 || map == 42 || map == 44 || map == 51 || map == 52 || map == 54;

        // Groups only exist on the group maps.
        if (op == 3) return group;
        // Only creates and groups are tied to their sender.
        if (op != 0) return true;

        // Class 0x109D needs a group map and maps 46-49 allow only 0x109F.
        return !(arg == 0x109D && !group || map >= 46 && map <= 49 && arg != 0x109F);
    }

    /**
     * Checks a roster against the clients the party actually holds.
     *
     * @param m The decoded roster.
     * @return True when every entry names a present client.
     */

    private boolean roster(Rac3Message m) {
        // The width must match the party, or eight for a short party.
        if (m.u(1) != slots.length && !(m.u(1) == 8 && slots.length < 8)) return false;

        int tail = 3 + m.u(2) * 30;

        for (int i = 0; i < m.u(2); i++) {
            int tag = m.u(3 + i * 30);
            Session member = client(tag & 127);

            // Every entry names a present client and one of its real players.
            if (member == null || tag >> 7 >= member.getPlayers()) return false;
            // Appended session ids must belong to the named clients.
            if (m.size() > tail && m.word(tail + 8 * i) != member.getId()) return false;
        }

        return true;
    }

    /**
     * Accepts a host's settings object and takes over the seat assignment it describes. Settings
     * + 0xD0 is the team array, and a deathmatch without +0x19D is played individually.
     *
     * @param m The decoded settings.
     * @param extra The second half sent first in a wide party, or null.
     * @param target The session id the settings are addressed to.
     * @return True when the settings follow the rules and were applied.
     */

    private boolean settings(Rac3Message m, Rac3Message extra, int target) {
        int id = m.network(0);
        // The short layout has no revision field, so it counts as zero.
        long next = m.size() == 436 ? 0 : Integer.toUnsignedLong(m.network(436));

        // Settings keep one id and their revision only moves forward.
        if (settings != 0 && settings != id || revision != 0 && next <= revision) return false;
        // A settings id may not reuse a player's id.
        for (int player : players) if (player == id) return false;
        // A wide party sends its second half first, to the same recipient.
        if (slots.length > 8 && (extra == null || target != wideTarget || extra.network(0) != id
                || next != (extra.size() == 740 ? 0 : Integer.toUnsignedLong(extra.network(740))))) return false;

        int level = m.half(396);
        int game = m.word(400);
        boolean locked = party.getState() == MatchState.STARTED && map != 0;

        // A running match cannot change its map or mode.
        if (locked && (map != level || mode != game)) return false;

        Session[] roster = new Session[slots.length];
        int[] count = new int[slots.length];
        int[] sides = new int[slots.length];
        Arrays.fill(sides, -1);

        for (int slot = 0; slot < Math.max(8, slots.length); slot++) {
            // Seats past the eighth live in the wide half.
            Rac3Message source = slot < 8 ? m : extra;
            int at = slot < 8 ? 16 : 4;
            int stride = slot < 8 ? 8 : 16;
            int i = slot < 8 ? slot : slot - 8;
            int client = source.half(at + 28 * stride + 2 * i);

            // An unset seat has no client.
            if (client == 65535) continue;
            // Seats must name clients and slots inside the party.
            if (client >= slots.length || slot >= slots.length) return false;

            Session member = holder(client);

            // An inherited snapshot may still name the host that left.
            if (member == null) {
                // A running match keeps the slots of its present members.
                if (locked && slots[slot] != null) return false;

                continue;
            }

            // A client fills only its own players' seats.
            if (++count[client] > member.getPlayers() || locked && slots[slot] != null && slots[slot] != member) return false;
            // Seat values must stay inside the game's ranges.
            if (source.half(at + 30 * stride + 2 * i) > 8 || source.half(at + 24 * stride + 2 * i) >= 22
                    || source.half(at + 26 * stride + 2 * i) >= 24 || !source.terminated(at + 16 * i, 16)
                    || !source.terminated(at + 16 * stride + 8 * i, 5)) return false;

            int side = source.half(at + 26 * stride + 2 * i);

            // Individual deathmatch has no teams.
            if ((game != 2 || m.u(16 + 0x19D) != 0) && side < (game == 2 ? 8 : 2)) sides[slot] = side;
            roster[slot] = member;
        }

        boolean solo = game == 2 && m.u(16 + 0x19D) == 0;
        boolean changed = individual != solo;
        individual = solo;

        for (int i = 0; i < slots.length; i++) {
            // An unchanged seat needs no update.
            if (slots[i] == roster[i] && teams[i] == sides[i]) continue;
            // A new occupant does not inherit the old player's object.
            if (slots[i] != roster[i]) players[i] = 0;

            slots[i] = roster[i];
            teams[i] = sides[i];
            changed = true;
            Log.debug("Roster party=" + party.getCode() + " session=" + (slots[i] == null ? 0 : slots[i].getId())
                    + " slot=" + i + " team=" + sides[i] + ".");
        }

        changed |= map != level;
        revision = next;

        // Only the first settings is a creation.
        if (settings == 0) objectLog("create", party.getHost(), id, -1);

        settings = id;
        map = level;
        mode = game;
        rules = m.word(16 + 0x184);
        // func_L39_00670438 reads the frag limit and capture target from consecutive bytes.
        limit = game == 2 ? m.u(16 + 0x197) : game == 1 ? m.u(16 + 0x198) : 0;
        started = m.half(256) >= 7;

        // Clients only hear about a roster that changed.
        if (changed) party.publishRoster();

        return true;
    }

    /**
     * Accepts the creation of a player object by the console that holds its slot.
     *
     * @param m The decoded player object.
     * @param sender The member who sent it.
     * @param index The sender's client index.
     * @return True when the player may be created or was already created.
     */

    private boolean player(Rac3Message m, Session sender, int index) {
        int slot = m.word(100);
        int id = m.network(0);

        // The sender must hold the slot, and the id its client index.
        if (slots[slot] != sender || id == settings || id >>> 16 != index || m.word(72) >>> 24 != index << 4) return false;
        // A resend of the same player stays accepted.
        if (players[slot] == id) return true;
        // A slot holds one player at a time.
        if (players[slot] != 0) return false;

        // A player id belongs to one slot.
        for (int other : players) if (other == id) return false;

        players[slot] = id;
        objectLog("create", sender, id, slot);
        return true;
    }

    /**
     * Releases the settings object or a player object, if the sender may.
     *
     * @param id The object id.
     * @param sender The member who sent the release.
     * @return True when the sender owned the object.
     */

    private boolean release(int id, Session sender) {
        // Only the host releases the shared settings object.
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
            // A player is released only by the console holding its slot.
            if (players[i] != id || slots[i] != sender) continue;

            players[i] = 0;
            objectLog("destroy", sender, id, i);
            return true;
        }

        return false;
    }

    /**
     * Logs an object event at verbose level.
     *
     * @param event Either create or destroy.
     * @param sender The member who caused it.
     * @param id The object id.
     * @param slot The player slot, or -1 for the settings object.
     */

    private void objectLog(String event, Session sender, int id, int slot) {
        // Skip building the message unless verbose logging is on.
        if (Log.isVerbose()) Log.verbose("Relay object " + event + " party=" + party.getCode() + " generation=" + generation
                + " session=" + sender.getId() + " client=" + party.getSlot(sender) + " slot=" + slot + " id=" + id + ".");
    }

    /**
     * Finds the present member behind a client index.
     *
     * @param index The client index.
     * @return The member, or null when nobody present holds it.
     */

    private Session client(int index) {
        // A member who is away cannot act as a client.
        for (Session member : party.getMembers()) if (party.getSlot(member) == index && !member.isAway()) return member;

        return null;
    }

    /**
     * Finds the member behind a client index, present or away.
     *
     * @param index The client index.
     * @return The member, or null when nobody holds it.
     */

    private Session holder(int index) {
        for (Session member : party.getMembers()) if (party.getSlot(member) == index) return member;

        return null;
    }

    /**
     * Finds a member by session id.
     *
     * @param target The session id.
     * @return The member, or null when it is not in the party.
     */

    private Session recipient(int target) {
        for (Session member : party.getMembers()) if (member.getId() == target) return member;

        return null;
    }

    /**
     * Tells whether a member holds the slot of one of its players. The ordinal counts the member's
     * own slots from zero.
     *
     * @param sender The member.
     * @param ordinal Which of the member's players.
     * @return True when the member has that player.
     */

    private boolean owns(Session sender, int ordinal) {
        // Counting down finds the sender's n-th slot.
        for (Session slot : slots) if (slot == sender && ordinal-- == 0) return true;

        return false;
    }

    /**
     * Lists the seated players with their local index, slot and team.
     *
     * @return The seats in slot order.
     */

    List<Party.Seat> seats() {
        List<Party.Seat> seats = new ArrayList<>();
        int[] local = new int[slots.length];

        for (int slot = 0; slot < slots.length; slot++) {
            Session member = slots[slot];

            // An empty slot has no seat.
            if (member != null) seats.add(new Party.Seat(member.getId(), local[party.getSlot(member)]++, slot, teams[slot]));
        }

        return List.copyOf(seats);
    }

    /**
     * Finds the team a console's players share.
     *
     * @param member The member.
     * @return The team, or -1 when its players are not all on one team.
     */

    int team(Session member) {
        int count = 0;
        int team = -1;

        for (int slot = 0; slot < slots.length; slot++) {
            // Only the member's own slots count.
            if (slots[slot] != member) continue;
            // A console shares a team only when all its seats agree.
            if (teams[slot] < 0 || team != -1 && team != teams[slot]) return -1;

            team = teams[slot];
            count++;
        }

        // Every player of the console must be seated.
        return count == member.getPlayers() ? team : -1;
    }

    int map() {
        return map;
    }

    int mode() {
        return mode;
    }

    int rules() {
        return rules;
    }

    int limit() {
        return limit;
    }

    /**
     * Zero disables markers while settings are absent or deathmatch is individual.
     *
     * @return The map for ping markers, or zero.
     */

    int pingMap() {
        return individual ? 0 : map;
    }

    /**
     * @return True when the deathmatch is played without teams.
     */

    boolean individual() {
        return individual;
    }

    /**
     * Earlier recipients require consecutive TCP relays for these pairs.
     *
     * @return True while a scores or wide settings send awaits its pair.
     */

    boolean pendingPair() {
        return scores >= 0 || wide != null;
    }
}
