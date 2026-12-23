package com.openrac.server.game.voice;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.values.VoiceMode;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.datagrams.SecureLink;

import java.util.List;

/**
 * Who could hear whom when a party or a public room last changed. It never changes itself: a new
 * one with a new revision takes its place, so the datagram loop reads it without a lock.
 * @param revision The number a frame must be recorded against.
 * @param members The members with voice.
 */

record VoiceAudience(int revision, List<Member> members) {
    /**
     * @param session The session to look for.
     * @return Its member entry, or null when it is not in the audience.
     */

    Member find(Session session) {
        for (Member member : members) if (member.session == session) return member;

        return null;
    }

    /**
     * Writes the audience as its members are told of it.
     * @param mode Who hears whom.
     * @return The packet.
     */

    OutgoingPacket serialize(VoiceMode mode) {
        OutgoingPacket packet = new OutgoingPacket(Packets.VOICE_ROSTER.ordinal());

        packet.writeInt(revision);
        packet.writeUnsignedByte(mode.ordinal());
        packet.writeUnsignedByte(members.size());

        for (Member member : members) {
            packet.writeInt(member.session.getId());
            // Members with no side get no audio of their own.
            packet.writeUnsignedByte(member.side >= 0 ? 1 : 0);
        }

        return packet;
    }

    /**
     * One endpoint at the moment its session and seats were checked.
     * @param session The session.
     * @param link Its secure link.
     * @param side The members it talks with, or -1 for none.
     */

    record Member(Session session, SecureLink link, int side) {
        /**
         * @param party The party to check against, or null for a public room.
         * @param router The router of that party or room.
         * @return Whether the member is still there with the same link.
         */

        boolean isPresent(Party party, VoiceRouter router) {
            return session.getParty() == party && (party != null || session.getSocial().getVoice() == router) && !session.isAway()
                    && session.getDatagrams().getSecure() == link;
        }
    }
}
