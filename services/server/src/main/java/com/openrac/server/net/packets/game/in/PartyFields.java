package com.openrac.server.net.packets.game.in;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.ErrorPacket;
import com.openrac.common.utils.Utils;
import com.openrac.server.game.campaign.CampaignRelay;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.system.constants.PartyConstants;
import com.openrac.server.system.constants.SessionConstants;

/**
 * Reads the fields several requests share, each of which older clients may leave out. A broken
 * one closes the connection.
 */

final class PartyFields {
    /**
     * Reads the game family a request may end with, such as "rac1-60-1" or "rac2-pal-1".
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     * @return The family, empty for none, or null when it was invalid and the connection is closed.
     */

    static String readFamily(Connection connection, InputBuffer payload) {
        // Shipped clients stop before the family.
        String family = payload.size() > 0 ? payload.readString() : "";

        // Families are only compared, so anything but short printable ASCII is broken.
        if (!family.isEmpty() && !Utils.isWord(family, PartyConstants.MAX_FAMILY_LENGTH)) {
            connection.reject("sent an invalid game family");
            return null;
        }

        return family;
    }

    /**
     * @param family A family as read, empty for none.
     * @return The family, or the one of every client from before families.
     */

    static String orDefault(String family) {
        return family.isEmpty() ? PartyConstants.DEFAULT_FAMILY : family;
    }

    /**
     * Refuses a request that names another game's family, whose messages the client could not read,
     * or the campaign's, which only versioned requests know.
     * @param session The session that sent it.
     * @param family The family it names.
     * @return Whether it was refused.
     */

    static boolean refuseOther(Session session, String family) {
        // Most ask for their own.
        if (AdmissionRules.isOfGame(session, family) && !CampaignRelay.isCampaign(family)) return false;

        session.send(new ErrorPacket(Opcodes.Error.OTHER_GAME, session.getClient().getGame().getFamily()));
        return true;
    }

    /**
     * Reads how many game slots the asker's console fills, which create, join and find may end with.
     * @param connection The connection that sent the request.
     * @param payload The rest of the request.
     * @return The count, 1 for older clients, or -1 when it was invalid and the connection is closed.
     */

    static int readPlayers(Connection connection, InputBuffer payload) {
        // Older clients stop before it, with one player each.
        int players = payload.size() > 0 ? payload.readUnsignedByte() : 1;

        // No console has none, or more than a room's local players.
        if (players < 1 || players > SessionConstants.MAX_LOCAL_PLAYERS) {
            connection.reject("sent an invalid player count");
            return -1;
        }

        return players;
    }

    /**
     * Keeps a party's name to printable ASCII, trimmed and cut to the limit, as clients draw lists
     * with a plain font.
     * @param text The name as the client sent it.
     * @return The name that is listed.
     */

    static String cleanDescription(String text) {
        String printable = text.replaceAll("[^ -~]", "").strip();

        return printable.substring(0, Math.min(printable.length(), PartyConstants.MAX_DESCRIPTION_LENGTH));
    }
}
