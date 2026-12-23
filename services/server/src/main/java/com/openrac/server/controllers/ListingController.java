package com.openrac.server.controllers;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.system.constants.RoomConstants;
import com.openrac.common.utils.Clock;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.party.AdmissionStage;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.party.PartyListing;
import com.openrac.server.game.party.PartySerializer;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.PartyConstants;

/**
 * Shows players the open parties of their game, oldest first, and lets a host say what its own
 * row carries. A list holds the membership lock, the monitor of {@link PartyController}, so every
 * row describes the same moment.
 */

public class ListingController {
    /**
     * Sends an older client the parties it could join: with room, of its game, not its own.
     * @param session The session asking.
     * @param family The session's game family.
     * @param withAdverts Whether each listing ends with its host's advert.
     */

    public static void send(Session session, String family, boolean withAdverts) {
        synchronized (PartyController.class) {
            OutputBuffer rows = new OutputBuffer();
            int count = 0;

            for (Party party : PartyController.getParties()) {
                // Its own party, a hidden one and other games are not offered.
                if (!isListed(party, session, family)) continue;

                // The list is for joining, and this one would refuse the asker.
                if (AdmissionRules.check(party, session, session.getPlayers(), AdmissionStage.ASKING) != null) continue;

                // The count is one byte, so the list is cut off here.
                if (count == PartyConstants.MAX_LISTED_PARTIES) break;

                // Only clients that asked for adverts can read past the description.
                rows.append(withAdverts ? PartySerializer.serializeListingWithAdvert(party) : PartySerializer.serializeListing(party));
                count++;
            }

            PartyPacket reply = new PartyPacket(Opcodes.Party.LIST);

            reply.writeUnsignedByte(count);
            reply.append(rows);
            session.send(reply);
        }
    }

    /**
     * Sends a newer client the parties of its game, with full and running ones marked.
     * @param session The session asking.
     * @param family The session's game family.
     * @param players The game slots its console fills.
     */

    public static void sendVersioned(Session session, String family, int players) {
        synchronized (PartyController.class) {
            OutputBuffer rows = new OutputBuffer();
            int count = 0;
            long now = Clock.now();

            for (Party party : PartyController.getParties()) {
                // A party without its host or barring the asker stays hidden.
                if (!isListed(party, session, family) || party.getSuccession().isPending() || !AdmissionRules.isVisible(party, session)) continue;

                OutputBuffer row = PartyListing.serialize(party, session, players, now);

                // The whole list has to fit one frame.
                if (count >= PartyConstants.MAX_LISTED_PARTIES
                        || rows.size() + row.size() + PartyConstants.LIST_HEADER_BYTES > NetworkConstants.MAX_FRAME_LENGTH) break;

                rows.append(row);
                count++;
            }

            PartyPacket reply = new PartyPacket(Opcodes.Party.LIST2);

            reply.writeUnsignedByte(RoomConstants.POLICY_VERSION);
            reply.writeUnsignedByte(count);
            reply.append(rows);
            session.send(reply);
        }
    }

    /**
     * @param party A party.
     * @param session The session asking.
     * @param family Its game family.
     * @return Whether a list may name it: of the same game, not the session's own and not hidden.
     */

    private static boolean isListed(Party party, Session session, String family) {
        return party.getFamily().equals(family) && party != session.getParty() && !party.getSettings().getPolicy().isHidden();
    }

    /**
     * Sets the bytes the host's party is listed with.
     * @param session The session asking.
     * @param advert The bytes, at most the advert limit.
     */

    public static void setAdvert(Session session, byte[] advert) {
        synchronized (PartyController.class) {
            Party party = HostController.requireHost(session);

            // Somebody else's listing is not the session's to change.
            if (party != null) party.getSettings().setAdvert(advert);
        }
    }
}
