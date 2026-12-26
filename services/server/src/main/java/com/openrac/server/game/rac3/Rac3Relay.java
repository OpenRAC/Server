package com.openrac.server.game.rac3;

import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.model.relay.RelayKind;
import com.openrac.server.game.match.Observation;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.rac3.layout.MessageLayout;
import com.openrac.server.game.room.GameMessage;
import com.openrac.server.game.room.GameRelay;
import com.openrac.server.game.room.PlayerNumber;
import com.openrac.server.game.room.RelaySend;
import com.openrac.server.game.room.SeatPlan;
import com.openrac.server.system.constants.Rac3Constants;

/** Up Your Arsenal's rooms, with the staging the port adds to them. */

public final class Rac3Relay extends GameRelay {
    private final RoomPacketRules packetRules;
    private final RosterRules rosterRules;

    /**
     * Creates the relay for a party, with every slot empty.
     * @param party The party this relay serves.
     */

    public Rac3Relay(Party party) {
        this(party, new GameSettings());
    }

    /**
     * @param party The party this relay serves.
     * @param settings Its settings, which the packet rules read too.
     */

    private Rac3Relay(Party party, GameSettings settings) {
        super(party, settings);

        packetRules = new RoomPacketRules(party, seats, settings);
        rosterRules = new RosterRules(party, seats);
    }

    /**
     * @param data The raw send, kind byte first.
     * @param width The number of client slots in the party.
     * @return The message, or null when it is malformed.
     */

    @Override
    protected GameMessage decode(byte[] data, int width) {
        return Rac3Message.decode(data, width);
    }

    /**
     * @param send The send.
     * @param scoresTarget The recipient of the last wide scores, or -1.
     * @return Whether the send follows the rules.
     */

    @Override
    protected boolean allows(RelaySend send, int scoresTarget) {
        return packetRules.allows(send, scoresTarget);
    }

    /**
     * @param send The send with the player object.
     * @return Whether the player may be created or was already created.
     */

    @Override
    protected boolean createPlayer(RelaySend send) {
        GameMessage message = send.message();
        int uid = message.getInt(Rac3Constants.PLAYER_UID_OFFSET);

        // Both ids name the client, and a player's UID has type 0.
        if (message.getNetworkInt(0) >>> 16 != send.client() || (uid >>> 24 & 15) != 0
                || PlayerNumber.getCreator(uid, seats.getSize()) != send.client()) return false;

        return players.create(send, message.getInt(Rac3Constants.PLAYER_SLOT_OFFSET));
    }

    /**
     * @param message The settings.
     * @param wide The half with the slots past the eighth, or null.
     * @param locked Whether a match runs.
     * @return The plan, or null when a seat breaks the rules.
     */

    @Override
    protected SeatPlan readSeats(GameMessage message, GameMessage wide, boolean locked) {
        return SeatReader.read(message, wide, party, seats, locked);
    }

    /**
     * @param message The end broadcast.
     * @param wide The scores past the eighth player, or null.
     * @return What the game told its players.
     */

    @Override
    protected Observation readEnd(GameMessage message, GameMessage wide) {
        return Observation.readBroadcast(message.body(), wide == null ? null : wide.body());
    }

    /**
     * @param send A send for staging or for a late player.
     * @return Whether the send follows the rules.
     */

    @Override
    protected boolean acceptOwn(RelaySend send) {
        return switch (send.message().kind()) {
            case WORLD_REQUEST, WORLD -> acceptWorld(send);
            default -> acceptStaging(send);
        };
    }

    /**
     * Judges the host's roster and what the others ask of it.
     * @param send The send.
     * @return Whether the send follows the rules.
     */

    private boolean acceptStaging(RelaySend send) {
        // Only the host publishes the roster.
        if (send.message().kind() == RelayKind.ROOM_STATE) return send.host() && rosterRules.isCurrent(send.message());

        // A member asks the host to change its own players while staging.
        return !send.host() && send.target() == party.getHost().getId() && seats.hasSeat(send.sender(), send.message().getByte(1))
                && party.getState() == MatchState.STAGING;
    }

    /**
     * Judges what a late player asks for and what the host answers. Only the host knows the match,
     * and only while it runs.
     * @param send The send.
     * @return Whether the send follows the rules.
     */

    private boolean acceptWorld(RelaySend send) {
        if (party.getState() != MatchState.STARTED) return false;

        // The answer goes to the one who asked.
        if (send.message().kind() == RelayKind.WORLD) return send.host() && !send.isBroadcast();

        return !send.host() && send.target() == party.getHost().getId();
    }

    /**
     * @param message A new object.
     * @return Whether its size is a player's.
     */

    @Override
    protected boolean isPlayer(GameMessage message) {
        return message.getSize() == Rac3Constants.PLAYER_OBJECT_BYTES;
    }

    /**
     * @param send An accepted room packet.
     * @return Whether it is the host's end broadcast with a known reason.
     */

    @Override
    protected boolean isEnd(RelaySend send) {
        return RoomPacketRules.isMatchEnd(send);
    }

    /**
     * @param message The settings.
     * @param other The half that waits.
     * @return Whether both have the same revision.
     */

    @Override
    protected boolean isSameEdition(GameMessage message, GameMessage other) {
        return GameSettings.readRevision(message, Rac3Constants.SHORT_SETTINGS_BYTES)
                == GameSettings.readRevision(other, MessageLayout.getWideSettingsBytes(seats.getSize()));
    }

    /**
     * @return Eight, the retail layouts' slots.
     */

    @Override
    protected int getOwnSlots() {
        return Rac3Constants.RETAIL_CLIENTS;
    }
}
