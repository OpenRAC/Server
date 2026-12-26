package com.openrac.server.game.room;

import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.server.game.match.Observation;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.MessageConstants;

/**
 * A game's authoritative settings slots and publishers. Owned by one party and used under its relay
 * lock. Session identity survives a roster reorder and prevents reuse of a departed client's
 * objects. An elected host inherits the shared settings object. Each game brings the layouts of its
 * own messages.
 */

public abstract class GameRelay extends RoomState {
    private WideHalves halves = WideHalves.NONE;

    /**
     * Creates the relay for a party, with every slot empty.
     * @param party The party this relay serves.
     * @param settings The game's empty settings.
     */

    protected GameRelay(Party party, SharedSettings settings) {
        super(party, settings);
    }

    /**
     * Reads a send and checks it against the game's fixed layouts.
     * @param data The raw send, kind byte first.
     * @param width The number of client slots in the party.
     * @return The message, or null when it is malformed.
     */

    protected abstract GameMessage decode(byte[] data, int width);

    /**
     * Applies the rules of a room packet's channel.
     * @param send The send.
     * @param scoresTarget The recipient of the last wide scores, or -1.
     * @return Whether the send follows the rules.
     */

    protected abstract boolean allows(RelaySend send, int scoresTarget);

    /**
     * Judges a player object.
     * @param send The send.
     * @return Whether the player may be created or was already created.
     */

    protected abstract boolean createPlayer(RelaySend send);

    /**
     * Reads the seats of a settings object and its second half.
     * @param message The settings.
     * @param wide The half with the slots past the game's own, or null.
     * @param locked Whether a match runs, which keeps present members in their slots.
     * @return The plan, or null when a seat breaks the rules.
     */

    protected abstract SeatPlan readSeats(GameMessage message, GameMessage wide, boolean locked);

    /**
     * Reads the end of a match.
     * @param message The end broadcast.
     * @param wide The half with the scores past the game's own slots, or null.
     * @return What the game told its players.
     */

    protected abstract Observation readEnd(GameMessage message, GameMessage wide);

    /**
     * Notes what an accepted room packet says about the match.
     * @param message The packet.
     */

    protected void note(GameMessage message) {}

    /**
     * Judges the port's own sends for staging and for late players, which not every game has.
     * @param send The send.
     * @return Whether the send follows the rules.
     */

    protected boolean acceptOwn(RelaySend send) {
        return false;
    }

    /**
     * @param message A new object, of a size the game has.
     * @return Whether it is a player.
     */

    protected abstract boolean isPlayer(GameMessage message);

    /**
     * @param send The send with a new object.
     * @return Whether the object names its sender where this game does.
     */

    protected boolean isOwn(RelaySend send) {
        return send.message().getNetworkInt(MessageConstants.OBJECT_CREATOR_OFFSET) == send.client();
    }

    /**
     * Tells whether a send certifies the match's end.
     * @param send An accepted room packet.
     * @return Whether it is the host's end broadcast with a known reason.
     */

    protected abstract boolean isEnd(RelaySend send);

    /**
     * @param message The settings.
     * @param other The second half that waits, for the same object.
     * @return Whether both were published together.
     */

    protected boolean isSameEdition(GameMessage message, GameMessage other) {
        return true;
    }

    /**
     * @return The slots the game's own layouts have. A wider party sends second halves.
     */

    protected abstract int getOwnSlots();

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
        settings.elect();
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
        RelaySend send = new RelaySend(sender, party.getSlot(sender), sender == party.getHost(), target, data, decode(data, seats.getSize()));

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
        GameMessage message = send.message();

        // Senders need a slot, must be present, and cannot self-target.
        if (send.client() < 0 || sender.isAway() || message == null || send.target() == sender.getId()) return false;

        return switch (message.kind()) {
            case ROOM_PACKET -> acceptRoomPacket(send, waiting);
            case OBJECT -> acceptObject(send, waiting);
            // Anyone may release, but only what it owns.
            case OBJECT_RELEASE -> release(message.getNetworkInt(0), sender);
            case OBJECT_WIDE -> acceptWideSettings(send);
            case MATCH_END_WIDE -> acceptWideScores(send);
            case ROOM_STATE, ROOM_REQUEST, WORLD_REQUEST, WORLD -> acceptOwn(send);
            // An empty send needs no checking.
            case REPLAY -> true;
            // Only the host may send a non-empty one.
            case KINDS -> message.getSize() == 0 || send.host();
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
        if (!allows(send, waiting.scoresTarget())) return false;

        note(send.message());

        // Any other packet leaves the match running.
        if (!isEnd(send)) return true;

        party.getMatch().stopVoting("MATCH_END");

        // Signed results need a witness to the actual broadcast.
        if (party.getMatch().getTracker() != null && party.getRelay().canReach(send.sender(), send.target()))
            party.getMatch().getTracker().corroborate(readEnd(send.message(), isWide() ? waiting.scores() : null));

        return true;
    }

    /**
     * Judges a new object. A client creates its own players, but only the host makes settings.
     * @param send The send.
     * @param waiting The halves that waited when it arrived.
     * @return Whether the object was taken over.
     */

    private boolean acceptObject(RelaySend send, WideHalves waiting) {
        GameMessage message = send.message();

        // Nobody publishes under another client's name.
        if (!isOwn(send)) return false;

        // Settings belong to the whole party, a player to its console.
        if (isPlayer(message)) return createPlayer(send);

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

    private boolean applySettings(GameMessage message, WideHalves waiting, int target) {
        // The revision never moves back, or an old copy would win.
        if (!settings.canFollow(message)) return false;

        // A custom map plays in the place of its base map.
        if (!party.getSettings().getMap().fits(settings.readMap(message))) return false;

        // A settings id may not reuse a player's id.
        if (seats.hasPlayer(message.getNetworkInt(0))) return false;

        // A wide party sends its second half first.
        if (isWide() && !(waiting.isFor(message, target) && isSameEdition(message, waiting.settings()))) return false;

        boolean locked = party.getState() == MatchState.STARTED && settings.getMap() != 0;
        boolean sameGame = settings.getMap() == settings.readMap(message) && settings.getMode() == settings.readMode(message);

        // A running match cannot change its map or mode.
        if (locked && !sameGame) return false;

        SeatPlan plan = readSeats(message, waiting.settings(), locked);

        // One bad seat refuses the whole object.
        if (plan == null) return false;

        boolean moved = seats.apply(plan);
        boolean changed = moved || settings.isIndividual() != plan.individual() || settings.getMap() != settings.readMap(message);

        // Only the first settings is a creation.
        if (settings.getId() == 0) log.logObject("create", party.getHost(), message.getNetworkInt(0), MessageConstants.NO_SLOT);

        settings.apply(message, plan.individual());

        // Clients only hear about a roster that changed.
        if (changed) party.publishRoster();

        return true;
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
            log.logObject("destroy", sender, id, MessageConstants.NO_SLOT);
            settings.release();
            seats.removeEveryone();
            party.publishRoster();
            staging();

            return true;
        }

        return players.release(id, sender);
    }

    /**
     * Earlier recipients require consecutive TCP relays for these pairs.
     * @return Whether a scores or wide settings send awaits its pair.
     */

    public boolean hasPendingPair() {
        return halves.isWaiting();
    }

    /**
     * @return Whether the party has slots past the game's own.
     */

    private boolean isWide() {
        return seats.getSize() > getOwnSlots();
    }
}
