package com.openrac.server.game.rac4;

import com.openrac.common.net.packets.model.rac4.GameMode;
import com.openrac.common.net.packets.model.rac4.RoomChannel;
import com.openrac.server.game.match.Observation;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.room.GameMessage;
import com.openrac.server.game.room.GameRelay;
import com.openrac.server.game.room.RelaySend;
import com.openrac.server.game.room.SeatPlan;
import com.openrac.server.system.constants.MessageConstants;
import com.openrac.server.system.constants.Rac4Constants;

/** Deadlocked's rooms, whose settings object has every slot of the game's own ten. */

public final class Rac4Relay extends GameRelay {
    private final ArenaSettings settings;
    private final ChannelRules channelRules;

    /**
     * Creates the relay for a party, with every slot empty.
     * @param party The party this relay serves.
     */

    public Rac4Relay(Party party) {
        this(party, new ArenaSettings(party.getSettings()));
    }

    /**
     * @param party The party this relay serves.
     * @param settings Its settings, which the channel rules read too.
     */

    private Rac4Relay(Party party, ArenaSettings settings) {
        super(party, settings);

        this.settings = settings;
        channelRules = new ChannelRules(party, seats, settings);
    }

    /**
     * @param data The raw send, kind byte first.
     * @param width The number of client slots in the party.
     * @return The message, or null when it is malformed.
     */

    @Override
    protected GameMessage decode(byte[] data, int width) {
        return Rac4Message.decode(data, width);
    }

    /**
     * @param send The send.
     * @param scoresTarget The recipient of the last wide scores, or -1.
     * @return Whether the send follows the rules.
     */

    @Override
    protected boolean allows(RelaySend send, int scoresTarget) {
        return channelRules.allows(send, scoresTarget);
    }

    /**
     * @param send The send with the player object, whose layout names the sender.
     * @return Whether the player may be created or was already created.
     */

    @Override
    protected boolean createPlayer(RelaySend send) {
        return players.create(send, send.message().getInt(Rac4Constants.PLAYER_SLOT_OFFSET));
    }

    /**
     * @param message The settings.
     * @param wide The half with the slots past the tenth, or null.
     * @param locked Whether a match runs.
     * @return The plan, or null when a seat breaks the rules.
     */

    @Override
    protected SeatPlan readSeats(GameMessage message, GameMessage wide, boolean locked) {
        boolean individual = settings.getHostRules().isIndividual(settings.readMode(message));

        return ArenaSeats.read(message, wide, party, seats, locked, individual);
    }

    /**
     * @param message The end broadcast.
     * @param wide The scores past the tenth player, or null.
     * @return What the game told its players.
     */

    @Override
    protected Observation readEnd(GameMessage message, GameMessage wide) {
        return MatchEnd.read(message.body(), wide == null ? null : wide.body(), GameMode.get(getMode()), isIndividual());
    }

    /**
     * Notes the rules the host sends its players.
     * @param message An accepted packet.
     */

    @Override
    protected void note(GameMessage message) {
        // The other packets belong to the match itself.
        if (message.getByte(1) == RoomChannel.MATCH_RULES.ordinal()) settings.setRules(message);
    }

    /**
     * @param message A new object.
     * @return Whether its size is a player's.
     */

    @Override
    protected boolean isPlayer(GameMessage message) {
        return message.getSize() == Rac4Constants.PLAYER_OBJECT_BYTES;
    }

    /**
     * @param send The send with a new object.
     * @return Whether its sender owns it. An inherited one still names the host that made it.
     */

    @Override
    protected boolean isOwn(RelaySend send) {
        return send.message().getNetworkInt(MessageConstants.OBJECT_OWNER_OFFSET) == send.client();
    }

    /**
     * @param send An accepted room packet.
     * @return Whether it is the host's end broadcast with a known reason.
     */

    @Override
    protected boolean isEnd(RelaySend send) {
        return ChannelRules.isMatchEnd(send);
    }

    /**
     * @return Ten, the slots of the game's own layouts.
     */

    @Override
    protected int getOwnSlots() {
        return Rac4Constants.OWN_SLOTS;
    }
}
