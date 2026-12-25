package com.openrac.server.net.packets;

import io.netty.channel.ChannelHandlerContext;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.RoutedPacket;
import com.openrac.server.net.packets.game.in.IncomingAccountPacket;
import com.openrac.server.net.packets.game.in.IncomingCardPacket;
import com.openrac.server.net.packets.game.in.IncomingChatPacket;
import com.openrac.server.net.packets.game.in.IncomingDataPacket;
import com.openrac.server.net.packets.game.in.IncomingGameAdminPacket;
import com.openrac.server.net.packets.game.in.IncomingHelloPacket;
import com.openrac.server.net.packets.game.in.IncomingIntegrityPacket;
import com.openrac.server.net.packets.game.in.IncomingInvitePacket;
import com.openrac.server.net.packets.game.in.IncomingMapsPacket;
import com.openrac.server.net.packets.game.in.IncomingPartyPacket;
import com.openrac.server.net.packets.game.in.IncomingPingPacket;
import com.openrac.server.net.packets.game.in.IncomingRelayPacket;
import com.openrac.server.net.packets.game.in.IncomingReportPacket;
import com.openrac.server.net.packets.game.in.IncomingResultsPacket;
import com.openrac.server.net.packets.game.in.IncomingRoomsPacket;
import com.openrac.server.net.packets.game.in.IncomingStatsPacket;
import com.openrac.server.net.packets.game.in.IncomingStatusPacket;
import com.openrac.server.net.packets.game.in.IncomingTimePacket;
import com.openrac.server.net.packets.game.in.IncomingUiPacket;
import com.openrac.server.net.packets.game.in.IncomingWhisperPacket;
import com.openrac.server.net.packets.hub.in.IncomingAdminPacket;
import com.openrac.server.net.packets.hub.in.IncomingErrorPacket;
import com.openrac.server.net.packets.hub.in.IncomingHubPacket;
import com.openrac.server.net.packets.hub.in.IncomingReceiptPacket;
import com.openrac.server.net.packets.model.IncomingPacket;

import java.util.EnumMap;
import java.util.Map;

/**
 * Finds the class that handles each packet id, for players' connections and for the link to the
 * hub. A packet a side does not take has no entry.
 */

public class PacketRouter {
    private static final Map<Packets, IncomingPacket> game = new EnumMap<>(Packets.class);
    private static final Map<Packets, RoutedPacket<ChannelHandlerContext>> hub = new EnumMap<>(Packets.class);

    static {
        game.put(Packets.GAME_ADMIN, new IncomingGameAdminPacket());
        game.put(Packets.REPORT, new IncomingReportPacket());
        game.put(Packets.STATUS, new IncomingStatusPacket());
        game.put(Packets.HELLO, new IncomingHelloPacket());
        game.put(Packets.PARTY, new IncomingPartyPacket());
        game.put(Packets.INVITE, new IncomingInvitePacket());
        game.put(Packets.ROOMS, new IncomingRoomsPacket());
        game.put(Packets.WHISPER, new IncomingWhisperPacket());
        game.put(Packets.CHAT, new IncomingChatPacket(false));
        game.put(Packets.CHAT2, new IncomingChatPacket(true));
        game.put(Packets.CARD, new IncomingCardPacket());
        game.put(Packets.STATS, new IncomingStatsPacket());
        game.put(Packets.RESULTS, new IncomingResultsPacket());
        game.put(Packets.PING, new IncomingPingPacket());
        game.put(Packets.DATA, new IncomingDataPacket());
        game.put(Packets.RELAY, new IncomingRelayPacket(false));
        game.put(Packets.RELAY_STATE, new IncomingRelayPacket(true));
        game.put(Packets.ACCOUNT, new IncomingAccountPacket());
        game.put(Packets.INTEGRITY, new IncomingIntegrityPacket());
        game.put(Packets.TIME, new IncomingTimePacket());
        game.put(Packets.UI, new IncomingUiPacket());
        game.put(Packets.MAPS, new IncomingMapsPacket());

        hub.put(Packets.ADMIN, new IncomingAdminPacket());
        hub.put(Packets.RESULTS, new IncomingReceiptPacket());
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

    public static RoutedPacket<ChannelHandlerContext> getHub(Packets packet) {
        return hub.get(packet);
    }
}
