package com.openrac.server.game.rac4;

import com.openrac.common.net.packets.model.rac4.RoomChannel;
import com.openrac.common.system.constants.ResultConstants;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.room.GameMessage;
import com.openrac.server.game.room.PlayerNumber;
import com.openrac.server.game.room.RelaySend;
import com.openrac.server.game.room.SeatTable;
import com.openrac.server.game.room.SenderRules;
import com.openrac.server.system.constants.MessageConstants;
import com.openrac.server.system.constants.Rac4Constants;

/**
 * Who may send which of Deadlocked's room packets: the channel names the player, the host or the
 * console the packet has to come from.
 */

final class ChannelRules {
    private final SeatTable seats;
    private final ArenaSettings settings;
    private final SenderRules senders;

    /**
     * @param party The party the packets are relayed in.
     * @param seats Who holds each slot.
     * @param settings The game's settings.
     */

    ChannelRules(Party party, SeatTable seats, ArenaSettings settings) {
        this.seats = seats;
        this.settings = settings;
        senders = new SenderRules(party, seats);
    }

    /**
     * Applies the per channel rules of a room packet. Damage, vehicles and the events of network
     * objects come from whichever console believes it should send them.
     * @param send The send.
     * @param scoresTarget The recipient of the last wide scores, or -1.
     * @return Whether the send follows the rules.
     */

    boolean allows(RelaySend send, int scoresTarget) {
        GameMessage message = send.message();
        RoomChannel channel = RoomChannel.get(message.getByte(1));

        // Gameplay traffic is refused until settings name a map.
        if (channel.ordinal() < RoomChannel.ROOM_JOIN_REQUEST.ordinal() && channel != RoomChannel.MATCH_STATE && settings.getMap() == 0) return false;

        return switch (channel) {
            // Only the console of the player in byte 2 sends.
            case PLAYER_STATE_CHANGE, PLAYER_SPAWN -> senders.isHolder(send, message.getByte(2));
            // The victim's own console reports its death.
            case PLAYER_KILLED -> senders.isHolder(send, message.getByte(4));
            // A wide party sends the other scores first, to the same recipient.
            case MATCH_STATE -> send.host() && (seats.getSize() <= Rac4Constants.OWN_SLOTS || send.target() == scoresTarget);
            // Only the owning console sends for one of its players.
            case PLAYER_STATE_STREAM -> seats.hasSeat(send.sender(), message.getByte(MessageConstants.STREAM_FLAGS_OFFSET) >> 1 & 1);
            // Only the shooter's own console sends.
            case WEAPON_FIRE -> senders.isHolder(send, PlayerNumber.getShooter(message, seats.getSize()));
            // The shooter's owner tells the target's, who knows claims.
            case HIT_CLAIM -> senders.isHolder(send, message.getByte(MessageConstants.HIT_CLAIM_SHOOTER_OFFSET))
                    && senders.isForHolder(send, message.getByte(MessageConstants.HIT_CLAIM_TARGET_OFFSET));
            // A player count must match what the sender registered.
            case ROOM_JOIN_REQUEST -> !send.host() && senders.isToHost(send) && message.getInt(2) == send.sender().getPlayers();
            // The host speaks for every slot, the others for theirs.
            case SLOT_UPDATE -> send.host() || senders.isHolder(send, message.getInt(2));
            case PLAY_ON_ALONE, ROOM_JOIN_ANSWER, MATCH_RULES -> send.host();
            default -> true;
        };
    }

    /**
     * Tells whether a send certifies the match's end. A unicast or an unreliable typed frame cannot,
     * since not every player hears it.
     * @param send An accepted send.
     * @return Whether it is the host's end broadcast with a known reason.
     */

    static boolean isMatchEnd(RelaySend send) {
        GameMessage message = send.message();

        // Only the host's broadcast ends a match.
        if (!send.host() || !send.isBroadcast() || message.getByte(1) != RoomChannel.MATCH_STATE.ordinal()) return false;

        int reason = message.getByte(Rac4Constants.MATCH_REASON_OFFSET);

        return message.getByte(Rac4Constants.MATCH_EVENT_OFFSET) == Rac4Constants.MATCH_END_EVENT
                && reason > ResultConstants.UNFINISHED && reason <= ResultConstants.TIME_OVER && send.isReliable();
    }
}
