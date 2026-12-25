package com.openrac.server.game.session;

import com.openrac.common.net.packets.out.UdpPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.game.party.AdmissionRules;
import com.openrac.server.net.discovery.ServerListing;
import com.openrac.server.system.constants.ConnectionConstants;

/**
 * Writes the offer a client gets with its session: the UDP port with its token, the token to come
 * back with and what the server lets this client use. A first greeting, a reconnect and a resume
 * each send their own form of it, as clients read each of them differently.
 */

public final class SessionOffers {
    /**
     * Writes the part every offer starts with.
     * @param session The session.
     * @param keyFeature The feature bit of the login this connection may use, or 0.
     * @return The offer, to be completed.
     */

    private static UdpPacket create(Session session, int keyFeature) {
        return new UdpPacket(session.getDatagrams().getToken(), ConnectionConstants.PORT, ConnectionConstants.FEATURES | keyFeature,
                session.getPresence().getResumeToken());
    }

    /**
     * Writes the offer of a first greeting. Shipped clients read HELLO as it was, so it goes apart.
     * @param session The new session.
     * @param features The client's own feature bits.
     * @param keyFeature The feature bit of the login this connection may use, or 0.
     * @return The offer.
     */

    public static UdpPacket createGreeting(Session session, int features, int keyFeature) {
        UdpPacket offer = create(session, keyFeature);

        // Clients consume the final chat byte before checking the discovery policy.
        if ((features & CapabilityConstants.CLIENT_POLICY) != 0) offer.writeString(ServerListing.getPolicy().getHash());

        // Chat is offered only to clients that asked for it.
        if ((features & CapabilityConstants.CLIENT_CHAT) != 0)
            offer.writeUnsignedByte(getMenuFlags(session) | (ServerListing.getPolicy().locked() ? CapabilityConstants.OFFER_LOCKED : 0));

        return offer;
    }

    /**
     * Writes the offer of a client that proved it holds the session by its old link.
     * @param session The session it took back.
     * @param counts Whether the client counts RELAY packets.
     * @return The offer.
     */

    public static UdpPacket createReconnect(Session session, boolean counts) {
        UdpPacket offer = create(session, 0);

        offer.writeString(ServerListing.getPolicy().getHash());

        // It sends the rest again.
        if (counts) offer.writeInt(session.getRelay().getLog().getReceived());

        offer.writeUnsignedByte(getMenuFlags(session));

        return offer;
    }

    /**
     * Writes the offer of a client that logged in again before it came back.
     * @param session The session it took back.
     * @param chats Whether both of its connections negotiated chat.
     * @param filters Whether the new connection speaks versioned admission.
     * @return The offer.
     */

    public static UdpPacket createResume(Session session, boolean chats, boolean filters) {
        UdpPacket offer = create(session, 0);

        // Chat is offered only when both connections can chat.
        if (chats)
            offer.writeUnsignedByte(CapabilityConstants.OFFER_CHAT | session.getClient().getQuickMatchOffer() | (filters ? CapabilityConstants.OFFER_FILTERS : 0));

        return offer;
    }

    /**
     * @param session A session.
     * @return Whether its client may come back without logging in again.
     */

    public static boolean allowsReconnect(Session session) {
        return session.getClient().hasRooms() && session.getClient().canResume() && AdmissionRules.isSecure(session);
    }

    /**
     * @param session A session whose client negotiated chat.
     * @return What its menus may show.
     */

    private static int getMenuFlags(Session session) {
        ClientProfile client = session.getClient();
        int flags = CapabilityConstants.OFFER_CHAT | client.getQuickMatchOffer();

        // Older clients keep the browser without policies.
        if (session.hasFilters()) flags |= CapabilityConstants.OFFER_FILTERS;

        // Notices are read from their own packet.
        if (client.hasExtension(CapabilityConstants.EXT_NOTICES)) flags |= CapabilityConstants.OFFER_NOTICES;

        // Invitations and quick returns come with the named rooms.
        if (!client.hasRooms()) return flags;

        flags |= CapabilityConstants.OFFER_ROOMS;

        // The client shows its inbox only when offered.
        if (client.hasExtension(CapabilityConstants.EXT_INVITES)) flags |= CapabilityConstants.OFFER_INVITES;

        // Only a secure link can prove who it was.
        if (allowsReconnect(session)) flags |= CapabilityConstants.OFFER_RECONNECT;

        return flags;
    }
}
