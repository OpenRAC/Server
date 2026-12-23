package com.openrac.server.game.party;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.model.relay.RoomChannel;
import com.openrac.server.game.fairplay.Flags;
import com.openrac.server.game.relay.RelayFrame;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.MatchConstants;

import java.util.List;

/**
 * How a party's members behave in a match: what they report of each other, who stands still and
 * whether the host holds up. Observations, departures, host changes and seats all have to agree,
 * so every method holds the party's own lock.
 */

public final class PartyConduct {
    private final Party party;
    private final Flags flags = new Flags(MatchConstants.FAIRPLAY_AFK);

    /**
     * @param party The party whose members are watched.
     */

    PartyConduct(Party party) {
        this.party = party;
    }

    /**
     * Watches for players who stand still, which the creator asked for.
     */

    public void enableIdleRule() {
        synchronized (party) {
            flags.enableIdle();
        }
    }

    /**
     * Takes a member's report on another.
     * @param sender The member reporting.
     * @param opcode The kind of report.
     * @param body The rest of the report.
     */

    public void observe(Session sender, int opcode, InputBuffer body) {
        synchronized (party) {
            PartyRelay relay = party.getRelay();

            // A newcomer has seen nothing it could report yet.
            if (relay.hasRules() && !party.isJoining(sender))
                flags.receive(party, sender, relay.getRules().getMap(), relay.getRules().getMode(), opcode, body, System.nanoTime());
        }
    }

    /**
     * Notes movement a member sent. Only the continuous four-pad stream measures silence, never a
     * sparse command or a replay.
     * @param sender The member that sent it.
     * @param frame The frame.
     */

    void observeMovement(Session sender, RelayFrame frame) {
        PartyRelay relay = party.getRelay();

        // Other games and other channels say nothing about standing still.
        if (relay.hasRules() && frame.getChannel() == RoomChannel.PLAYER_STATE_STREAM)
            flags.movement(party, sender, relay.getRules().getMap(), relay.getRules().getMode(), System.nanoTime());
    }

    /**
     * Forgets what was seen before a new generation.
     * @param generation The new movement generation, zero while staging.
     * @param members The members now here.
     */

    void reset(int generation, List<Session> members) {
        flags.reset(generation, members);
    }

    /**
     * @param now The time in nanoseconds.
     * @return Whether a running match should move to another host.
     */

    public boolean isHostUnstable(long now) {
        synchronized (party) {
            return party.getState() == MatchState.STARTED && flags.unstable(party.getHost(), now);
        }
    }

    /**
     * @param member A member.
     * @param now The time in nanoseconds.
     * @return Whether the creator's rule removes it for standing still.
     */

    public boolean isIdle(Session member, long now) {
        synchronized (party) {
            return party.getSettings().getPolicy().removesIdle() && party.getState() == MatchState.STARTED && !member.isAway()
                    && flags.idle(member, party.getSeats(), now);
        }
    }

    /**
     * @param actor The member asking for the removal.
     * @param member The member to remove.
     * @return A reason the server worked out itself, safe for the operational log.
     */

    public KickReason getKickReason(Session actor, Session member) {
        synchronized (party) {
            // Only a host selection is classified as idle removal.
            if (!party.isHost(actor)) return KickReason.MODERATOR;

            // A retained seat has no current input stream.
            if (member.isAway()) return KickReason.HOST_AWAY;

            // Missing summaries leave the ordinary host decision intact.
            if (flags.idle(member, party.getSeats(), System.nanoTime())) return KickReason.HOST_IDLE;

            return KickReason.HOST;
        }
    }
}
