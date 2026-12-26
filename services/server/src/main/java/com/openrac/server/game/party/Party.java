package com.openrac.server.game.party;

import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.model.servers.ServerRoom;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.server.controllers.RosterController;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.PartyConstants;

import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * A group of players linked under one host. The host's game is authoritative, so members' game
 * data goes to the host and the host's goes to the members. Its room holds a number of game slots,
 * which a console with two local players fills two of. The party owns who is in it and who hosts;
 * its settings, creator, sanctions, relay, match and conduct are objects of their own.
 *
 * Two locks guard it. Membership, the host and the settings only change under the membership lock,
 * the monitor of {@link PartyController}. What the relay and the match read while they change also
 * holds this party's own monitor, always taken second. The host, the members and the match's state
 * can be read from any thread without either.
 */

public class Party {
    private final String code;
    private final String description;
    private final String family; // The host's game family: only its own family sees or joins it.
    private final int size; // Game slots it holds: what its host asked for, within its family's.
    private final long created = System.currentTimeMillis();
    private final String reportGroup = UUID.randomUUID().toString();

    private final PartyMembers members;
    private final PartyCreator creator;
    private final PartySettings settings;
    private final PartyRelay relay;
    private final PartyMatch match = new PartyMatch(this);
    private final PartyConduct conduct = new PartyConduct(this);
    private final PartySanctions sanctions = new PartySanctions(this);
    private final HostSuccession succession = new HostSuccession(this);

    private volatile Session host; // Read from other members' threads, written under the party lock.
    private int epoch; // One more at each change of host.

    /**
     * Creates a party with its host as the first member.
     * @param code The join code.
     * @param host The session that created the party.
     * @param description The sanitised text shown in party lists, empty for none.
     * @param family The host's game family.
     * @param size The game slots it holds.
     */

    public Party(String code, Session host, String description, String family, int size) {
        boolean readable = PartyConstants.RELAYED_FAMILIES.contains(family);

        this.code = code;
        this.host = host;
        this.description = description;
        this.family = family;
        this.size = size;
        this.members = new PartyMembers(host, size);
        this.creator = new PartyCreator(host);
        this.settings = new PartySettings(size, readable);
        this.relay = new PartyRelay(this, readable);
    }

    /**
     * Sends membership and settings together, after INFO and SLOTS.
     */

    public synchronized void publishRoster() {
        // Joining members must learn the member list first.
        if (members.hasJoining()) return;

        RosterController.publish(this, members.getAll());
        relay.publish();
    }

    /**
     * Sends a packet to every member.
     * @param packet The packet to send.
     */

    public void broadcast(OutgoingPacket packet) {
        for (Session member : members.getAll()) member.send(packet);
    }

    /**
     * Adds a member, which hears nobody's frames until {@link #admit(Session)}. Called under the
     * membership lock, once a slot was found.
     * @param session The session joining.
     */

    public synchronized void add(Session session) {
        members.add(session);
    }

    /**
     * Lets a newcomer that has its member list hear the others' frames. Called under the
     * membership lock.
     * @param session The session that joined.
     */

    public synchronized void admit(Session session) {
        members.admit(session);

        // Late joins belong in the result even after leaving early.
        if (getState() == MatchState.STARTED) match.addParticipant(session);

        relay.refresh();
        match.join(session);
    }

    /**
     * Removes a member. Called under the membership lock.
     * @param session The session leaving.
     * @param reason How it left.
     */

    public synchronized void remove(Session session, Participation reason) {
        match.leave(session, reason);
        relay.leave(session);
        members.remove(session, getState() == MatchState.STARTED);
        relay.refresh();
    }

    /**
     * Makes the session the host. Called under the membership lock.
     * @param session The new host.
     * @return The new epoch.
     */

    public synchronized int changeHost(Session session) {
        relay.changeHost();

        host = session;
        settings.revise();
        relay.refresh();

        epoch++;
        match.elect(session, epoch);

        return epoch;
    }

    /**
     * Takes a member back on its new connection. Called under the membership lock.
     * @param session The session that resumed.
     */

    public synchronized void resume(Session session) {
        match.resume(session);
        relay.resume(session);
    }

    /**
     * @return The party as the hub sees it, read under the relay's lock.
     */

    public synchronized ServerRoom snapshot() {
        // Only Up Your Arsenal's settings can be read so far.
        int map = relay.hasRules() ? relay.getRules().getMap() : 0;
        int mode = relay.hasRules() ? relay.getRules().getMode() : 0;

        return new ServerRoom(code, family, map, mode, host.getId(), relay.getMovement().getGeneration(), getState(), size, description,
                Base64.getEncoder().encodeToString(settings.getAdvert()), created);
    }

    /**
     * @param session A session to check.
     * @return Whether the session is the party's host.
     */

    public boolean isHost(Session session) {
        return session == host;
    }

    /**
     * @param session A member.
     * @return Whether it is still waiting for its member list.
     */

    boolean isJoining(Session session) {
        return members.isJoining(session);
    }

    /**
     * @return The join code.
     */

    public String getCode() {
        return code;
    }

    /**
     * @return The host's session.
     */

    public Session getHost() {
        return host;
    }

    /**
     * @return How often the host has changed.
     */

    int getEpoch() {
        return epoch;
    }

    /**
     * @return The text shown in party lists, empty for none.
     */

    public String getDescription() {
        return description;
    }

    /**
     * @return The host's game family, which every member plays.
     */

    public String getFamily() {
        return family;
    }

    /**
     * @return How many game slots the party holds, the host included.
     */

    public int getSize() {
        return size;
    }

    /**
     * @return Unique report group, independent of reusable party codes.
     */

    public String getReportGroup() {
        return reportGroup;
    }

    /**
     * @return The current members, host included.
     */

    public List<Session> getMembers() {
        return members.getAll();
    }

    /**
     * @param session A member.
     * @return Its slot, or -1 when it is not a member.
     */

    public int getSlot(Session session) {
        return members.getSlot(session);
    }

    /**
     * @return Whether a slot is neither held nor kept by the running match.
     */

    public boolean hasFreeSlot() {
        return members.getFreeSlot() >= 0;
    }

    /**
     * @return The game slots the members' consoles fill.
     */

    public int getPlayers() {
        return members.getPlayers();
    }

    /**
     * @return Where the match stands, as the host last said.
     */

    public MatchState getState() {
        return match.getState();
    }

    /**
     * @return A snapshot suitable for chat, voice and marker routing.
     */

    public List<Seat> getSeats() {
        return relay.getSeats();
    }

    /**
     * Finds a member's team. A shared display cannot deliver a private message to only one of its
     * players.
     * @param member Sending or receiving console.
     * @return Its team, or -1 until every local player is placed on the same team.
     */

    public int getTeam(Session member) {
        return relay.getTeam(member);
    }

    /**
     * @return Who opened the party.
     */

    public PartyCreator getCreator() {
        return creator;
    }

    /**
     * @return The policy, the revision and the advert.
     */

    public PartySettings getSettings() {
        return settings;
    }

    /**
     * @return Whom the party silenced or removed.
     */

    public PartySanctions getSanctions() {
        return sanctions;
    }

    /**
     * @return Who hosts next.
     */

    public HostSuccession getSuccession() {
        return succession;
    }

    /**
     * @return How the members behave in a match.
     */

    public PartyConduct getConduct() {
        return conduct;
    }

    /**
     * @return What the members send each other.
     */

    public PartyRelay getRelay() {
        return relay;
    }

    /**
     * @return The match, its result and its votes.
     */

    public PartyMatch getMatch() {
        return match;
    }

    /**
     * Takes the host's word on its match. Called under the membership lock.
     * @param state Whether the match is staging or started.
     * @param open Whether a started match still takes newcomers.
     */

    public synchronized void setState(MatchState state, boolean open) {
        // A repeated state only moves the door.
        if (getState() != state) {
            // Going back to staging ends the match that was on.
            if (state == MatchState.STARTED) match.start();
            else {
                match.finish();
                relay.endMatch();
                match.returnToStaging();
            }

            settings.revise();
            relay.publishVoice();
            relay.refresh();
        }

        match.setOpen(open);

        // Back in staging, the slots of those who left are free again.
        if (state == MatchState.STAGING) members.releaseSlots();
    }

    /**
     * One local player in the host settings accepted by the game relay. Team -1 means individual play.
     * @param session The console's session id.
     * @param local The local player index on that console.
     * @param slot The game slot the player fills.
     * @param team The player's team, or -1 for individual play.
     */

    public record Seat(int session, int local, int slot, int team) {
    }
}
