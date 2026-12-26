package com.openrac.server.controllers;

import io.netty.channel.Channel;

import com.openrac.common.net.datagrams.OutgoingDatagram;
import com.openrac.common.net.packets.out.DataPacket;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.game.session.SessionMetrics.Counter;

import java.util.function.Consumer;

/**
 * Passes on the data the server never reads, which follows the party's links: from a member to
 * its host, and from the host to one member or all. It comes over TCP or in a datagram.
 */

public class ForwardController {
    /**
     * Forwards game data along the party's links, unread.
     * @param session The session that sent the data.
     * @param target From the host, a member's session id or the broadcast target.
     * @param data The data.
     */

    public static void forward(Session session, int target, byte[] data) {
        Party party = session.getParty();

        // Data sent outside a party has nowhere to go.
        if (party == null) return;

        // Game data flows every frame, so only build the line when shown.
        if (Log.isVerbose()) Log.verbose("Data from session " + session.getId() + " to " + target + " in party " + party.getCode() + ": " + data.length + " bytes.");

        DataPacket packet = new DataPacket(session.getId(), data);

        forward(party, session, target, member -> member.send(packet));
    }

    /**
     * Forwards game state that arrived in a datagram, over UDP where a recipient has bound it.
     * @param udp The server's datagram channel.
     * @param session The session that sent the state.
     * @param target From the host, a member's session id or the broadcast target.
     * @param state The state.
     */

    public static void forwardState(Channel udp, Session session, int target, byte[] state) {
        Party party = session.getParty();

        // State sent outside a party has nowhere to go.
        if (party == null) return;

        // State flows every frame, so only build the line when shown.
        if (Log.isVerbose())
            Log.verbose("State from session " + session.getId() + " to " + target + " in party " + party.getCode() + ": " + state.length + " bytes.");

        byte[] datagram = new OutgoingDatagram(session.getId(), state).toByteArray();
        DataPacket fallback = new DataPacket(session.getId(), state);

        forward(party, session, target, member -> deliverState(udp, member, datagram, fallback));
    }

    /**
     * Hands game data the server never reads to each recipient, along the party's links. It takes
     * no lock, as nothing about the data has to agree with the members.
     * @param party The sender's party.
     * @param sender The member that sent the data.
     * @param target From the host, a member's session id or the broadcast target.
     * @param delivery Sends the data to one recipient.
     */

    private static void forward(Party party, Session sender, int target, Consumer<Session> delivery) {
        Session host = party.getHost();

        // A member's data only ever goes to the authoritative host.
        if (sender != host) {
            // A host that dropped receives nothing until it is back.
            if (!host.isAway()) delivery.accept(host);

            return;
        }

        for (Session member : party.getMembers()) {
            // The host has its own data, and a dropped member hears nothing.
            if (member == host || member.isAway()) continue;

            // Broadcast reaches everyone, otherwise only the named member.
            if (target == NetworkConstants.BROADCAST || member.getId() == target) delivery.accept(member);
        }
    }

    /**
     * Sends game state over UDP once a member has bound an address, otherwise over TCP.
     * @param udp The server's datagram channel.
     * @param member The recipient.
     * @param datagram The encoded STATE datagram.
     * @param fallback The same state as a data packet.
     */

    private static void deliverState(Channel udp, Session member, byte[] datagram, DataPacket fallback) {
        // The hub hears how much of a player's traffic each way carries.
        if (member.getDatagrams().send(udp, datagram)) {
            member.getMetrics().count(Counter.DATAGRAMS);
            return;
        }

        member.getMetrics().count(Counter.FALLBACKS);
        member.send(fallback);
    }
}
