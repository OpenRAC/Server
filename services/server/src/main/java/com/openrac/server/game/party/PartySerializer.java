package com.openrac.server.game.party;

import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.game.session.Session;

import java.util.List;

/**
 * Writes a party for its members and for those who might join. Nothing here takes a lock: the
 * controllers call it under the membership lock, and the advert is replaced whole.
 */

public final class PartySerializer {
    /**
     * Writes the party as a party list shows it.
     * @param party The party.
     * @return The code, the host's name, the players, the size limit and the description.
     */

    public static OutputBuffer serializeListing(Party party) {
        OutputBuffer buffer = new OutputBuffer();

        buffer.writeString(party.getCode());
        buffer.writeString(party.getHost().getName());
        buffer.writeUnsignedByte(party.getPlayers());
        buffer.writeUnsignedByte(party.getSize());
        buffer.writeString(party.getDescription());

        return buffer;
    }

    /**
     * Writes the party as a party list shows it, followed by its advert.
     * @param party The party.
     * @return The listing, then the advert's length short and its bytes.
     */

    public static OutputBuffer serializeListingWithAdvert(Party party) {
        OutputBuffer buffer = serializeListing(party);

        appendAdvert(party, buffer);

        return buffer;
    }

    /**
     * Writes the bytes the host lists its party with.
     * @param party The party.
     * @param buffer The buffer to append to: a length short, then the bytes.
     */

    public static void appendAdvert(Party party, OutputBuffer buffer) {
        // One read, as the host may replace it meanwhile.
        byte[] advert = party.getSettings().getAdvert();

        buffer.writeShort((short) advert.length);
        buffer.writeBytes(advert);
    }

    /**
     * Writes each member's stable slot, which stays the member's while it is in the party.
     * @param party The party.
     * @param reader The member it is for.
     * @return The member count, each member's id and slot, then the party's size. Clients that know
     * the campaign get one more byte: whether the party plays it, as an invitation does not say.
     */

    public static OutputBuffer serializeSlots(Party party, Session reader) {
        OutputBuffer buffer = new OutputBuffer();

        buffer.writeUnsignedByte(party.getMembers().size());

        for (Session member : party.getMembers()) {
            buffer.writeInt(member.getId());
            // A member on its way out has given its slot back.
            buffer.writeUnsignedByte(Math.max(party.getSlot(member), 0));
        }

        // Newer readers learn the capacity here.
        buffer.writeUnsignedByte(party.getSize());

        // Older readers get what they always got.
        if (reader.getClient().hasExtension(CapabilityConstants.EXT_CAMPAIGN)) buffer.writeUnsignedByte(party.getSettings().isCampaign() ? 1 : 0);

        return buffer;
    }

    /**
     * Writes a newcomer as the others hear of it.
     * @param party The party it joined.
     * @param member The newcomer.
     * @param withSlot Whether the reader takes its slot after the name.
     * @return The session id and name, then its slot for slot readers.
     */

    public static OutputBuffer serializeJoined(Party party, Session member, boolean withSlot) {
        OutputBuffer buffer = member.serialize();

        // Shipped clients stop at the name.
        if (withSlot) buffer.writeUnsignedByte(party.getSlot(member));

        return buffer;
    }

    /**
     * Writes the party as a new member sees it.
     * @param party The party.
     * @return The code, the host's id, the member count, each member, the description, then, once
     * either means something, the host's epoch and the ids of the members away.
     */

    public static OutputBuffer serializeInfo(Party party) {
        OutputBuffer buffer = new OutputBuffer();

        buffer.writeString(party.getCode());
        buffer.writeInt(party.getHost().getId());
        buffer.writeUnsignedByte(party.getMembers().size());

        for (Session member : party.getMembers()) buffer.append(member.serialize());

        buffer.writeString(party.getDescription());

        List<Session> away = party.getMembers().stream().filter(Session::isAway).toList();

        // Most parties have neither, and shipped clients stop at the description.
        if (party.getEpoch() == 0 && away.isEmpty()) return buffer;

        buffer.writeInt(party.getEpoch());
        buffer.writeUnsignedByte(away.size());

        for (Session member : away) buffer.writeInt(member.getId());

        return buffer;
    }
}
