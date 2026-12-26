package com.openrac.server.game.rac3;

import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.server.game.match.Observation;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.rac3.layout.MessageLayout;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.Rac3Constants;

import java.util.List;

/**
 * Up Your Arsenal's authoritative settings slots and publishers. Owned by one party and used
 * under its relay lock. Session identity survives a roster reorder and prevents reuse of a
 * departed client's objects. An elected host inherits the shared settings object.
 */

public final class Rac3Relay {

    private final Party party;
    private final SeatTable seats;
    private final GameSettings settings = new GameSettings();
    private final RoomPacketRules packetRules;
    private final RosterRules rosterRules;
    private final PlayerObjects players;
    private final RelayLog log;

    private WideHalves halves = WideHalves.NONE;

    /**
     * Creates the relay for a party, with every slot empty.
     * @param party The party this relay serves.
     */

    public Rac3Relay(Party party) {
        this.party = party;
        seats = new SeatTable(party);
        packetRules = new RoomPacketRules(party, seats, settings);
        rosterRules = new RosterRules(party, seats);
        log = new RelayLog(party);
        players = new PlayerObjects(seats, settings, log);
    }

    /**
     * Forgets everything a departed member held, including a pending wide publication.
     * @param member The member who left.
     */

    public void leave(Session member) {
        seats.removeMember(member);
        halves = WideHalves.NONE;
    }

    /**
     * Resets the publication state after a new host is elected. The new host's settings must start
     * a fresh revision.
     */

    public void elect() {
        halves = WideHalves.NONE;
        settings.forgetRevision();
    }

    /**
     * Starts a new staging generation and forgets the players of the last match.
     */

    public void staging() {
        log.startGeneration();
        settings.setStaging();
        halves = WideHalves.NONE;
        seats.forgetPlayers();
    }

    /**
     * Judges one send from a member that is not movement.
     * @param sender The member who sent it.
     * @param target The session id it is addressed to, or zero for everyone.
     * @param data The raw send.
     * @return Whether the send may be relayed.
     */

    public boolean accept(Session sender, int target, byte[] data) {
        return accept(sender, target, data, false);
    }

    /**
     * Judges one send from a member. A send that reaches nobody is accepted unchecked, because the
     * creation snapshot of a host still alone carries an unset map and a send can name a member who
     * has just left. Refused sends are logged with their bytes at verbose level.
     * @param sender The member who sent it.
     * @param target The session id it is addressed to, or zero for everyone.
     * @param data The raw send.
     * @param movement True for movement, which can arrive between the halves of a wide publication.
     * @return Whether the send may be relayed.
     */

    public boolean accept(Session sender, int target, byte[] data, boolean movement) {
        RelaySend send = RelaySend.read(party, sender, target, data, seats.getSize());

        // The usual case: the send follows the rules.
        if (check(send, movement)) return true;

        // A frame nobody receives cannot change any game.
        if (send.client() >= 0 && target != sender.getId() && !party.getRelay().canReach(sender, target)) return true;

        log.logRefusal(send, settings.getMap());

        return false;
    }

    /**
     * Applies the rules for one kind of send and updates the relay state it implies.
     * @param send The send.
     * @param movement True for movement traffic.
     * @return Whether the send follows the rules.
     */

    private boolean check(RelaySend send, boolean movement) {
        WideHalves waiting = halves;

        // Movement can cross the two TCP halves of a wide publication.
        if (send.host() && !movement) halves = WideHalves.NONE;

        Session sender = send.sender();
        Rac3Message message = send.message();

        // Senders need a slot, must be present, and cannot self-target.
        if (send.client() < 0 || sender.isAway() || message == null || send.target() == sender.getId()) return false;

        return switch (message.kind()) {
            case ROOM_PACKET -> acceptRoomPacket(send, waiting);
            case OBJECT -> acceptObject(send, waiting);
            // Anyone may release, but only what it owns.
            case OBJECT_RELEASE -> release(message.getNetworkInt(0), sender);
            case OBJECT_WIDE -> acceptWideSettings(send);
            case MATCH_END_WIDE -> acceptWideScores(send);
            // Only the host publishes the roster.
            case ROOM_STATE -> send.host() && rosterRules.isCurrent(message);
            // A member asks the host to change its own players while staging.
            case ROOM_REQUEST -> !send.host() && send.target() == party.getHost().getId() && seats.hasSeat(sender, message.getByte(1))
                    && party.getState() == MatchState.STAGING;
            // An empty send needs no checking.
            case REPLAY -> true;
            // Only the host may send a non-empty one.
            case KINDS -> message.getSize() == 0 || send.host();
            // Only the host knows the match, and only while it runs.
            case WORLD_REQUEST -> !send.host() && send.target() == party.getHost().getId() && party.getState() == MatchState.STARTED;
            case WORLD -> send.host() && !send.isBroadcast() && party.getState() == MatchState.STARTED;
            default -> false;
        };
    }

    /**
     * Judges a room packet, and passes the host's end broadcast on to the match.
     * @param send The send.
     * @param waiting The halves that waited when it arrived.
     * @return Whether the send follows the rules.
     */

    private boolean acceptRoomPacket(RelaySend send, WideHalves waiting) {
        // Each channel has rules of its own.
        if (!packetRules.allows(send, waiting.scoresTarget())) return false;

        // Any other packet leaves the match running.
        if (!RoomPacketRules.isMatchEnd(send)) return true;

        party.getMatch().stopVoting("MATCH_END");

        // Signed results need a witness to the actual broadcast.
        if (party.getMatch().getTracker() != null && party.getRelay().canReach(send.sender(), send.target()))
            party.getMatch().getTracker().corroborate(Observation.readBroadcast(send.message().body(), isWide() ? waiting.scores().body() : null));

        return true;
    }

    /**
     * Judges a new object. A client creates its own players, but only the host makes settings.
     * @param send The send.
     * @param waiting The halves that waited when it arrived.
     * @return Whether the object was taken over.
     */

    private boolean acceptObject(RelaySend send, WideHalves waiting) {
        Rac3Message message = send.message();

        // Objects always name the client that creates them.
        if (message.getNetworkInt(Rac3Constants.OBJECT_CREATOR_OFFSET) != send.client()) return false;
        // The size tells the two objects apart.
        if (message.getSize() == Rac3Constants.PLAYER_OBJECT_BYTES) return players.create(send);

        return send.host() && applySettings(message, waiting, send.target());
    }

    /**
     * Holds the second half of wide settings until the settings follow.
     * @param send The send.
     * @return Whether the half was expected.
     */

    private boolean acceptWideSettings(RelaySend send) {
        // Only the host sends this, and only wide parties.
        if (!send.host() || !isWide()) return false;

        halves = halves.withSettings(send.message(), send.target());

        return true;
    }

    /**
     * Holds the wide half of the final scores until the end broadcast follows.
     * @param send The send.
     * @return Whether the half was expected.
     */

    private boolean acceptWideScores(RelaySend send) {
        // Only the host sends scores, for the whole party, mid-match.
        if (!send.host() || send.message().getByte(0) != seats.getSize() || party.getState() != MatchState.STARTED) return false;

        halves = halves.withScores(send.message(), send.target());

        return true;
    }

    /**
     * Accepts a host's settings object and takes over the seat assignment it describes.
     * @param message The decoded settings.
     * @param waiting The halves sent before it.
     * @param target The session id the settings are addressed to.
     * @return Whether the settings follow the rules and were applied.
     */

    private boolean applySettings(Rac3Message message, WideHalves waiting, int target) {
        // The revision never moves back, or an old copy would win.
        if (!settings.canFollow(message)) return false;
        // A custom map plays in the place of its base map.
        if (!party.getSettings().getMap().fits(GameSettings.readMap(message))) return false;
        // A settings id may not reuse a player's id.
        if (seats.hasPlayer(message.getNetworkInt(0))) return false;
        // A wide party sends its second half first.
        if (isWide() && !isOtherHalf(message, waiting, target)) return false;

        boolean locked = party.getState() == MatchState.STARTED && settings.getMap() != 0;
        boolean sameGame = settings.getMap() == GameSettings.readMap(message) && settings.getMode() == GameSettings.readMode(message);

        // A running match cannot change its map or mode.
        if (locked && !sameGame) return false;

        SeatPlan plan = SeatPlan.read(message, waiting.settings(), party, seats, locked);

        // One bad seat refuses the whole object.
        if (plan == null) return false;

        boolean moved = seats.apply(plan);
        boolean changed = moved || settings.isIndividual() != plan.individual() || settings.getMap() != GameSettings.readMap(message);

        // Only the first settings is a creation.
        if (settings.getId() == 0) log.logObject("create", party.getHost(), message.getNetworkInt(0), Rac3Constants.NO_SLOT);

        settings.apply(message, plan.individual());

        // Clients only hear about a roster that changed.
        if (changed) party.publishRoster();

        return true;
    }

    /**
     * Tells whether the waiting half belongs to a settings object.
     * @param message The settings.
     * @param waiting The halves sent before it.
     * @param target The session id the settings are addressed to.
     * @return Whether both halves share the recipient, the id and the revision.
     */

    private boolean isOtherHalf(Rac3Message message, WideHalves waiting, int target) {
        Rac3Message other = waiting.settings();

        return other != null && target == waiting.settingsTarget() && other.getNetworkInt(0) == message.getNetworkInt(0)
                && GameSettings.readRevision(message, Rac3Constants.SHORT_SETTINGS_BYTES)
                == GameSettings.readRevision(other, MessageLayout.getWideSettingsBytes(seats.getSize()));
    }

    /**
     * Releases the settings object or a player object, if the sender may.
     * @param id The object id.
     * @param sender The member who sent the release.
     * @return Whether the sender owned the object.
     */

    private boolean release(int id, Session sender) {
        // Only the host releases the shared settings object.
        if (settings.getId() == id && sender == party.getHost()) {
            log.logObject("destroy", sender, id, Rac3Constants.NO_SLOT);
            settings.release();
            seats.removeEveryone();
            party.publishRoster();
            staging();

            return true;
        }

        return players.release(id, sender);
    }

    /**
     * Lists the seated players with their local index, slot and team.
     * @return The seats in slot order.
     */

    public List<Party.Seat> getSeats() {
        return seats.getSeats();
    }

    /**
     * Finds the team a console's players share.
     * @param member The member.
     * @return The team, or -1 when its players are not all on one team.
     */

    public int getTeam(Session member) {
        return seats.getTeam(member);
    }

    /**
     * @return The map the settings name, or 0 without settings.
     */

    public int getMap() {
        return settings.getMap();
    }

    /**
     * @return The mode's number.
     */

    public int getMode() {
        return settings.getMode();
    }

    /**
     * @return The settings' rules word.
     */

    public int getRules() {
        return settings.getRules();
    }

    /**
     * @return The frag limit or capture target, 0 for neither.
     */

    public int getLimit() {
        return settings.getLimit();
    }

    /**
     * Zero disables markers while settings are absent or deathmatch is individual.
     * @return The map for ping markers, or zero.
     */

    public int getPingMap() {
        return settings.isIndividual() ? 0 : settings.getMap();
    }

    /**
     * @return Whether the deathmatch is played without teams.
     */

    public boolean isIndividual() {
        return settings.isIndividual();
    }

    /**
     * Earlier recipients require consecutive TCP relays for these pairs.
     * @return Whether a scores or wide settings send awaits its pair.
     */

    public boolean hasPendingPair() {
        return halves.isWaiting();
    }

    /**
     * @return Whether the party has slots past the retail eight.
     */

    private boolean isWide() {
        return seats.getSize() > Rac3Constants.RETAIL_CLIENTS;
    }
}
