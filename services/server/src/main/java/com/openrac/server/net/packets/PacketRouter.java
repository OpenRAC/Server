package com.openrac.server.net.packets;

import io.netty.channel.ChannelHandlerContext;

import com.openrac.server.net.packets.hub.in.IncomingAdminPacket;
import com.openrac.net.packets.Packets;
import com.openrac.server.discovery.Status;
import com.openrac.server.net.packets.game.in.IncomingAccountPacket;
import com.openrac.server.net.packets.game.in.IncomingCardPacket;
import com.openrac.server.net.packets.game.in.IncomingChatPacket;
import com.openrac.server.net.packets.game.in.IncomingDataPacket;
import com.openrac.server.net.packets.game.in.IncomingHelloPacket;
import com.openrac.server.net.packets.game.in.IncomingIntegrityPacket;
import com.openrac.server.net.packets.game.in.IncomingPartyPacket;
import com.openrac.server.net.packets.game.in.IncomingRelayPacket;
import com.openrac.server.net.packets.game.in.IncomingTimePacket;
import com.openrac.server.net.packets.game.in.IncomingUiPacket;
import com.openrac.server.net.packets.hub.in.IncomingErrorPacket;
import com.openrac.server.net.packets.hub.in.IncomingHubPacket;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.party.PingRouter;
import com.openrac.server.results.ResultPackets;

import java.util.EnumMap;
import java.util.Map;

/**
 * Finds the class that handles each packet id, for players' connections and for the link to the
 * hub. A packet a side does not take has no entry.
 */

public class PacketRouter {
    private static final Map<Packets, IncomingPacket> game = new EnumMap<>(Packets.class);
    private static final Map<Packets, com.openrac.net.packets.model.IncomingPacket<ChannelHandlerContext>> hub = new EnumMap<>(Packets.class);

    static {
        game.put(Packets.GAME_ADMIN, new com.openrac.server.moderation.GameAdmin(false));
        game.put(Packets.REPORT, new com.openrac.server.moderation.GameAdmin(true));
        game.put(Packets.STATUS, new Status());
        game.put(Packets.HELLO, new IncomingHelloPacket());
        game.put(Packets.PARTY, new IncomingPartyPacket());
        game.put(Packets.INVITE, new com.openrac.server.party.GameInvites());
        game.put(Packets.ROOMS, new com.openrac.server.chat.LobbyRooms());
        game.put(Packets.WHISPER, new IncomingChatPacket(true, true));
        game.put(Packets.CHAT, new IncomingChatPacket(false));
        game.put(Packets.CHAT2, new IncomingChatPacket(true));
        game.put(Packets.CARD, new IncomingCardPacket());
        game.put(Packets.STATS, new ResultPackets.LocalStats());
        game.put(Packets.RESULTS, new ResultPackets());
        game.put(Packets.PING, new PingRouter());
        game.put(Packets.DATA, new IncomingDataPacket());
        game.put(Packets.RELAY, new IncomingRelayPacket(false));
        game.put(Packets.RELAY_STATE, new IncomingRelayPacket(true));
        game.put(Packets.ACCOUNT, new IncomingAccountPacket());
        game.put(Packets.INTEGRITY, new IncomingIntegrityPacket());
        game.put(Packets.TIME, new IncomingTimePacket());
        game.put(Packets.UI, new IncomingUiPacket());

        hub.put(Packets.ADMIN, new IncomingAdminPacket());
        hub.put(Packets.RESULTS, new ResultPackets.Hub());
        hub.put(Packets.HUB, new IncomingHubPacket());
        hub.put(Packets.ERROR, new IncomingErrorPacket());
    }

    /**
     * @param packet The packet id a player's client sent.
     * @return What handles it, or null when a game server does not take it.
     */

    public static IncomingPacket getGame(Packets packet) {
        return game.get(packet);
    }

    /**
     * @param packet The packet id the hub sent.
     * @return What handles it, or null when a game server does not take it from the hub.
     */

    public static com.openrac.net.packets.model.IncomingPacket<ChannelHandlerContext> getHub(Packets packet) {
        return hub.get(packet);
    }
}
