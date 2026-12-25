package com.openrac.server.game.rac3;

import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.model.rac3.UnitOperation;
import com.openrac.common.net.packets.model.relay.RoomChannel;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.rac3.layout.PlayerNumber;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.datagrams.SecureLink;
import com.openrac.server.system.constants.Rac3Constants;

import java.util.Set;

/**
 * Who may send which room packet: the channel names the client, the host or the console the packet
 * has to come from.
 */

final class RoomPacketRules {
    // Maps with Shock Droids, whose units move in groups.
    private static final Set<Integer> GROUP_MAPS = Set.of(41, 42, 44, 51, 52, 54);

    private static final Set<Integer> LINK_MAPS = Set.of(41, 42, 45, 51, 52, 55);
    private static final Set<Integer> SINGLE_CLASS_MAPS = Set.of(46, 47, 48, 49);

    private final Party party;
    private final SeatTable seats;
    private final GameSettings settings;

    /**
     * @param party The party the packets are relayed in.
     * @param seats Who holds each slot.
     * @param settings The game's settings.
     */

    RoomPacketRules(Party party, SeatTable seats, GameSettings settings) {
        this.party = party;
        this.seats = seats;
        this.settings = settings;
    }

    /**
     * Applies the per channel rules of a room packet.
     * @param send The send.
     * @param scoresTarget The recipient of the last wide scores, or -1.
     * @return Whether the send follows the rules.
     */

    boolean allows(RelaySend send, int scoresTarget) {
        Rac3Message message = send.message();
        RoomChannel channel = RoomChannel.get(message.getByte(1));

        // Gameplay traffic is refused until settings name a map.
        if (channel.ordinal() < RoomChannel.ROOM_JOIN_REQUEST.ordinal() && channel != RoomChannel.MATCH_STATE && settings.getMap() == 0) return false;

        return switch (channel) {
            // Only the owner of the client in byte 2 sends.
            case PLAYER_STATE_CHANGE, PLAYER_SPAWN -> isHolder(send, message.getByte(2));
            // Only the console that owns the client in byte 4 reports it.
            case PLAYER_KILLED -> isHolder(send, message.getByte(4));
            case MATCH_STATE -> isMatchEventAllowed(send, scoresTarget);
            // Unit messages name the sender's client and follow the unit rules.
            case UNIT_MESSAGE -> message.getInt(Rac3Constants.UNIT_CLIENT_OFFSET) == send.client() && isUnitAllowed(message);
            // Only the owning console sends for one of its players.
            case PLAYER_STATE_STREAM -> seats.hasSeat(send.sender(), message.getByte(25) >> 1 & 1);
            // Only these maps link objects.
            case OBJECT_LINK -> LINK_MAPS.contains(settings.getMap());
            // The sender's client index must match the bits in word 2.
            case DELAYED_DIRECTED_MESSAGE -> (message.getInt(2) >> 10 & 7) == (send.client() & 7);
            // Only the shooter's own console sends.
            case WEAPON_FIRE -> isHolder(send, PlayerNumber.getShooter(message, seats.getSize()));
            // The shooter's owner tells the target's, who knows claims.
            case HIT_CLAIM -> isHolder(send, message.getByte(Rac3Constants.HIT_CLAIM_SHOOTER_OFFSET))
                    && isForHolder(send, message.getByte(Rac3Constants.HIT_CLAIM_TARGET_OFFSET));
            // A player count must match what the sender registered.
            case ROOM_JOIN_REQUEST -> message.getInt(2) == send.sender().getPlayers();
            case SLOT_UPDATE -> isSlotUpdateAllowed(send);
            // Only the host addresses one recipient.
            case ROOM_JOIN_ANSWER -> send.host() && !send.isBroadcast();
            // A member sends it to the host alone.
            case TALKING_FLAG -> !send.host() && isToHost(send);
            default -> true;
        };
    }

    /**
     * Tells whether a send certifies the match's end. The game's own end broadcast is reliable
     * (func_L39_00670C50), so a unicast or an unreliable typed frame cannot certify a finish.
     * @param send An accepted send.
     * @return Whether it is the host's end broadcast with a known reason.
     */

    static boolean isMatchEnd(RelaySend send) {
        Rac3Message message = send.message();

        // Only the host's broadcast ends a match.
        if (!send.host() || !send.isBroadcast() || message.getByte(1) != RoomChannel.MATCH_STATE.ordinal()) return false;

        int reason = message.getByte(Rac3Constants.MATCH_REASON_OFFSET);

        return message.getByte(Rac3Constants.MATCH_EVENT_OFFSET) == Rac3Constants.MATCH_END_EVENT
                && reason >= 1 && reason <= Rac3Constants.MATCH_REASONS && send.isReliable();
    }

    /**
     * @param send The send.
     * @param slot The slot it names.
     * @return Whether its sender holds that slot.
     */

    private boolean isHolder(RelaySend send, int slot) {
        return seats.getHolder(slot) == send.sender();
    }

    /**
     * @param send The send.
     * @param slot The slot it names.
     * @return Whether it goes to the holder of that slot alone, whose game repeats movement and so
     * knows claims.
     */

    private boolean isForHolder(RelaySend send, int slot) {
        Session holder = seats.getHolder(slot);
        SecureLink link = holder == null ? null : holder.getDatagrams().getSecure();

        return holder != null && send.target() == holder.getId() && link != null && link.hasRepeats();
    }

    /**
     * @param send The send.
     * @return Whether it goes to the party's host alone.
     */

    private boolean isToHost(RelaySend send) {
        return send.target() == party.getHost().getId();
    }

    /**
     * Judges a match event. In a wide party the end event follows its wide scores, to the same
     * recipient.
     * @param send The send.
     * @param scoresTarget The recipient of the last wide scores, or -1.
     * @return Whether the sender may announce it.
     */

    private boolean isMatchEventAllowed(RelaySend send, int scoresTarget) {
        int event = send.message().getByte(Rac3Constants.MATCH_EVENT_OFFSET);

        // Codes 0x80 and 0x81 come from anyone, the rest from the host.
        if (event >= Rac3Constants.FIRST_MATCH_EVENT && event <= Rac3Constants.LAST_MEMBER_EVENT) return true;

        boolean paired = seats.getSize() <= Rac3Constants.RETAIL_CLIENTS || send.target() == scoresTarget;

        return send.host() && (event != Rac3Constants.MATCH_END_EVENT || paired);
    }

    /**
     * Judges a slot state, which goes from the host to a recipient or from a player to the host.
     * @param send The send.
     * @return Whether the state may travel that way.
     */

    private boolean isSlotUpdateAllowed(RelaySend send) {
        int state = send.message().getByte(Rac3Constants.SLOT_STATE_OFFSET);
        int player = send.message().getInt(2);

        // States 2 to 4 go from the host to a recipient's player.
        if (state >= Rac3Constants.FIRST_HOST_SLOT_STATE && state <= Rac3Constants.LAST_HOST_SLOT_STATE) {
            Session recipient = party.getMembers().stream().filter(member -> member.getId() == send.target()).findFirst().orElse(null);

            return send.host() && recipient != null && player < recipient.getPlayers();
        }

        boolean playing = settings.isLaunched() || party.getState() == MatchState.STARTED;

        // Other states go to the host, state 8 only once started.
        return seats.hasSeat(send.sender(), player) && isToHost(send) && (state != Rac3Constants.IN_GAME_SLOT_STATE || playing);
    }

    /**
     * Judges a unit message by the map. The sender, its client index in the header and the UID's
     * creator nibble are already one client for a create or group. Every other op comes from
     * whichever console believes it should send it: any console destroys a unit it sees die or leave
     * the map, an attack message hands a Shock Droid to its target's console, and a handoff or claim
     * takes effect only when it falls due on each console. No relay-side owner can follow that.
     * @param message The decoded unit message.
     * @return Whether the map allows this op.
     */

    private boolean isUnitAllowed(Rac3Message message) {
        int map = settings.getMap();
        int unitClass = message.getInt(Rac3Constants.UNIT_ARGUMENT_OFFSET);

        return switch (UnitOperation.get(message.getInt(Rac3Constants.UNIT_OPERATION_OFFSET))) {
            // Groups only exist on the group maps.
            case GROUP -> GROUP_MAPS.contains(map);
            // Four maps only ever create one class.
            case CREATE -> (unitClass != Rac3Constants.UNIT_CLASS_SHOCK_DROID || GROUP_MAPS.contains(map))
                    && (!SINGLE_CLASS_MAPS.contains(map) || unitClass == Rac3Constants.UNIT_CLASS_109F);
            // Only creates and groups are tied to their sender.
            default -> true;
        };
    }
}
