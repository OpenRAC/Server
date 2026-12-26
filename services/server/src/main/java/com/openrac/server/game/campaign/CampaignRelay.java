package com.openrac.server.game.campaign;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.values.Denial;
import com.openrac.common.system.constants.CampaignConstants;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.server.game.relay.RelayFrame;
import com.openrac.server.game.session.ClientProfile;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.datagrams.SecureLink;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * What the server knows of a campaign's rooms: who can play together, which messages pass and how
 * they travel. It knows nothing of the game itself.
 */

public final class CampaignRelay {
    private CampaignRelay() {}

    /**
     * Compares two games. They run the same level in step, so nothing in them may differ. Mods
     * need no check, as the server takes no client with any.
     * @param host The host's client.
     * @param other Another client.
     * @return What keeps them apart, or NONE.
     */

    public static Denial compare(ClientProfile host, ClientProfile other) {
        // An older build does not know these rooms.
        if (!isCapable(other)) return Denial.PROTOCOL;

        // The discs hold their programs in other places.
        if (host.getRegion() != other.getRegion()) return Denial.DISC;

        return host.getBuild().equals(other.getBuild()) ? Denial.NONE : Denial.BUILD;
    }

    /**
     * @param target Whom a frame is for.
     * @param frame The frame.
     * @return Whether it is a message of these rooms, for as many as its channel goes to.
     */

    public static boolean allows(int target, RelayFrame frame) {
        CampaignChannel channel = frame.getCampaign();

        return channel != null && channel.isSized(frame.getLength()) && channel.takes(target != NetworkConstants.BROADCAST);
    }

    /**
     * Sends a frame to a member. Input goes over UDP, where a lost datagram holds nothing up: each
     * one repeats what its reader has not answered.
     * @param frame The frame.
     * @param data Its payload.
     * @param member The recipient.
     * @param now The time in nanoseconds.
     */

    public static void deliver(RelayFrame frame, byte[] data, Session member, long now) {
        SecureLink link = member.getDatagrams().getSecure();

        boolean sent = frame.getCampaign() == CampaignChannel.INPUT && link != null && link.hasInput()
                && link.send(Opcodes.Datagram.INPUT, () -> createInput(frame, data), now);

        // A path no probe has proven lately gets it both ways.
        if (sent && link.isConfirmed(now)) return;

        member.getRelay().submit(frame);
    }

    /**
     * @param frame An input frame.
     * @param data Its payload.
     * @return The body of its datagram: who sent it, then the message.
     */

    private static byte[] createInput(RelayFrame frame, byte[] data) {
        byte[] message = Arrays.copyOfRange(data, CampaignConstants.HEADER_BYTES, data.length);

        return ByteBuffer.allocate(Integer.BYTES + message.length).putInt(frame.getSender().getId()).put(message).array();
    }

    /**
     * @param client A client.
     * @return Whether it can play the campaign with others.
     */

    public static boolean isCapable(ClientProfile client) {
        return client.hasExtension(CapabilityConstants.EXT_CAMPAIGN) && !client.getBuild().isEmpty();
    }

    /**
     * @param family A game family.
     * @return Whether its rooms play the campaign.
     */

    public static boolean isCampaign(String family) {
        return CampaignConstants.FAMILY.equals(family);
    }
}
