package com.openrac.server.party;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.model.OutputBuffer;
import com.openrac.net.packets.out.PartyPacket;
import com.openrac.server.Constants;
import com.openrac.server.Session;
import com.openrac.server.moderation.ModerationStore;
import com.openrac.utils.Clock;

/** A full or running game stays visible. The opaque Medius advert never overrides server policy. */
public final class ListingV2 {
    static OutputBuffer row(Party party, Session viewer, int players, long now) {
        Session host = party.getHost();
        int reserved = PartyController.reserved(party, viewer, now);
        int flags = party.policy.flags();
        if (viewer.quickOffer() != 0) {
            long seconds = System.currentTimeMillis() / 1000;
            if (!ModerationStore.local.prefersSimilar(viewer, seconds) || ModerationStore.local.prefersSimilar(host, seconds))
                flags |= NetworkConstants.LIST_SUITS;
        }
        if (party.policy.password() != null) flags |= NetworkConstants.LIST_LOCKED;
        if (party.getPlayers() + reserved + players > party.admissionSize() || party.getFreeSlot() < 0) flags |= NetworkConstants.LIST_FULL;
        int local = viewer.latency.sample(now);
        int remote = host.latency.sample(now);
        OutputBuffer row = party.serializeListingWithAdvert();
        row.writeInt(party.revision);
        row.writeUnsignedByte(flags);
        row.writeUnsignedByte(party.getState().ordinal());
        row.writeUnsignedByte(reserved);
        row.writeUnsignedByte(party.policy.platforms());
        row.writeUnsignedByte(party.policy.inputs());
        row.writeShort((short) remote);
        row.writeShort((short) (local < 0 || remote < 0 ? -1 : local + remote));
        row.writeString(host.getContactKey());
        if (viewer.adminProtocol()) {
            boolean visible = host.card() != null && host.card().visible();
            row.writeUnsignedByte(visible ? host.card().platform() : 255);
            row.writeUnsignedByte(visible ? host.card().input() : 255);
            row.writeShort((short) party.policy.maxPing());
            row.writeUnsignedByte(party.policy.voice());
            row.writeUnsignedByte(party.policy.removeIdle() ? 1 : 0);
            int denial = party.policy.denial(viewer, host, now);
            if (viewer.getProtocol() != host.getProtocol()) denial = 6;
            else if (viewer.getWidth() < party.getSize()) denial = 7;
            row.writeUnsignedByte(denial);
        }
        return row;
    }

    static void send(Session viewer, String family, int locals) {
        synchronized (PartyController.class) {
            OutputBuffer rows = new OutputBuffer();
            int count = 0;
            long now = Clock.now();
            for (Party party : PartyController.parties()) {
                if (party == viewer.getParty() || !party.getFamily().equals(family) || party.isWaiting() || party.policy.hidden()
                        || !AdmissionPolicy.visible(party, viewer)) continue;
                OutputBuffer row = row(party, viewer, locals, now);
                if (count >= Constants.MAX_LISTED_PARTIES || rows.size() + row.size() + 8 > NetworkConstants.MAX_FRAME_LENGTH) break;
                rows.append(row);
                count++;
            }
            PartyPacket reply = new PartyPacket(Opcodes.Party.LIST2);
            reply.writeUnsignedByte(NetworkConstants.POLICY_VERSION);
            reply.writeUnsignedByte(count);
            reply.append(rows);
            viewer.send(reply);
        }
    }
}
