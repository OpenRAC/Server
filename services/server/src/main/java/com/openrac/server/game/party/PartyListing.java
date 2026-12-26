package com.openrac.server.game.party;

import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.values.Denial;
import com.openrac.common.system.constants.RoomConstants;
import com.openrac.server.controllers.ReservationController;
import com.openrac.server.game.campaign.CampaignRelay;
import com.openrac.server.game.chat.PlayerCard;
import com.openrac.server.game.moderation.ServerModeration;
import com.openrac.server.game.session.Session;

import java.util.concurrent.TimeUnit;

/**
 * Writes a party's row in the list newer clients read. A full or running game stays in it, marked
 * as such, and nothing in the host's opaque advert overrides what the server says. Called under
 * the membership lock.
 */

public final class PartyListing {
    /**
     * Adds what the newest menus show: the host's card and the rules the creator set.
     * @param row The row to append to.
     * @param party The party.
     * @param viewer The session the row is for.
     * @param now The time, as Clock.now().
     */

    private static void appendRules(OutputBuffer row, Party party, Session viewer, long now) {
        PartyPolicy policy = party.getSettings().getPolicy();
        PlayerCard card = party.getHost().getCard();
        boolean shown = card != null && card.visible();

        // A hidden card says nothing about the host's device.
        row.writeUnsignedByte(shown ? card.platform() : RoomConstants.UNKNOWN_CARD);
        row.writeUnsignedByte(shown ? card.input() : RoomConstants.UNKNOWN_CARD);
        row.writeShort((short) policy.maxPing());
        row.writeUnsignedByte(policy.voice().ordinal());
        row.writeUnsignedByte(policy.removesIdle() ? 1 : 0);
        row.writeUnsignedByte(getDenial(party, viewer, now).ordinal());
    }

    /**
     * @param host A party's host.
     * @param viewer The session looking for a game.
     * @return Whether the viewer takes any host, or the host too looks for players like itself.
     */

    private static boolean suits(Session host, Session viewer) {
        long seconds = TimeUnit.MILLISECONDS.toSeconds(System.currentTimeMillis());

        return !ServerModeration.local.getTrust().prefersSimilar(viewer, seconds) || ServerModeration.local.getTrust().prefersSimilar(host, seconds);
    }

    /**
     * @param party The party.
     * @param viewer The session the row is for.
     * @param now The time, as Clock.now().
     * @return Why the viewer could not join it, whatever its room or lock.
     */

    private static Denial getDenial(Party party, Session viewer, long now) {
        // A game that cannot play along is told so before any rule.
        if (viewer.getClient().getProtocol() != party.getHost().getClient().getProtocol()) return Denial.PROTOCOL;

        // So is one that knows no custom maps.
        if (party.getSettings().getMap().isCustom() && !viewer.getClient().hasMaps()) return Denial.PROTOCOL;

        // As is one that shows too few players.
        if (viewer.getClient().getWidth() < party.getSize()) return Denial.WIDTH;

        Denial difference = party.getSettings().isCampaign() ? CampaignRelay.compare(party.getHost().getClient(), viewer.getClient()) : Denial.NONE;

        return difference != Denial.NONE ? difference : party.getSettings().getPolicy().getDenial(viewer, party.getHost(), now);
    }

    /**
     * @param party The party.
     * @param viewer The session the row is for.
     * @param coming The players reserved and asking.
     * @return The creator's flags and those the server works out.
     */

    private static int getFlags(Party party, Session viewer, int coming) {
        PartyPolicy policy = party.getSettings().getPolicy();
        int flags = policy.flags();

        // Only menus with a quick match mark games, never custom maps.
        if (viewer.getClient().getQuickMatchOffer() != 0 && !party.getSettings().getMap().isCustom() && suits(party.getHost(), viewer)) flags |= RoomConstants.LIST_SUITS;

        // Older menus refuse a flag they do not know.
        if (viewer.getClient().canJoinLate() && party.getState() == MatchState.STARTED && AdmissionRules.takesNewcomer(party, viewer))
            flags |= RoomConstants.LIST_OPEN_MATCH;

        // The password itself is never part of a list.
        if (policy.password() != null) flags |= RoomConstants.LIST_LOCKED;

        // A party short of places or slots is full for this viewer.
        int bots = AdmissionRules.getBotPlaces(party, viewer);

        // Bots leave as soon as a player needs their places.
        if (party.getPlayers() - bots + coming > party.getSettings().getAdmissionSize() || !party.hasFreeSlot() && bots == 0) flags |= RoomConstants.LIST_FULL;

        return flags;
    }

    /**
     * Writes one party for one player.
     * @param party The party.
     * @param viewer The session the row is for.
     * @param players The game slots its console fills.
     * @param now The time, as Clock.now().
     * @return The row.
     */

    public static OutputBuffer serialize(Party party, Session viewer, int players, long now) {
        Session host = party.getHost();
        PartyPolicy policy = party.getSettings().getPolicy();
        int reserved = ReservationController.getReserved(party, viewer, now);
        int near = viewer.getLatency().getSample(now);
        int far = host.getLatency().getSample(now);

        OutputBuffer row = PartySerializer.serializeListingWithAdvert(party);

        row.writeInt(party.getSettings().getRevision());
        row.writeUnsignedByte(getFlags(party, viewer, reserved + players));
        row.writeUnsignedByte(party.getState().ordinal());
        row.writeUnsignedByte(reserved);
        row.writeUnsignedByte(policy.platforms());
        row.writeUnsignedByte(policy.inputs());
        row.writeShort((short) far);
        // One missing sample makes the sum unknown.
        row.writeShort((short) (near < 0 || far < 0 ? RoomConstants.UNKNOWN_PING : near + far));
        row.writeString(host.getContactKey());

        // Older menus stop at the host's key.
        if (viewer.hasAdminProtocol()) appendRules(row, party, viewer, now);

        // Only links that had an offer know what the number means.
        if (viewer.getClient().hasMaps()) row.writeShort((short) party.getSettings().getMap().getNumber());

        return row;
    }
}
