package com.openrac.server.controllers;

import io.netty.channel.ChannelFutureListener;

import com.openrac.common.net.packets.out.MapsPacket;
import com.openrac.common.net.packets.values.MapRefusal;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.game.maps.CustomMap;
import com.openrac.server.game.maps.DownloadSlots;
import com.openrac.server.game.maps.MapDownload;
import com.openrac.server.game.maps.MapThrottle;
import com.openrac.server.game.session.Session;
import com.openrac.server.game.session.SessionMaps;
import com.openrac.server.net.Connection;
import com.openrac.server.system.constants.MapConstants;

import java.net.InetAddress;

/**
 * Lets players download map files, each on a connection of its own next to the game's. A file is
 * named by its SHA-256 and a player by its ticket, so nothing a client sends ever becomes a path.
 */

public final class DownloadController {
    private static final DownloadSlots slots = new DownloadSlots(MapConstants.MAP_DOWNLOADS, MapConstants.MAP_DOWNLOADS_PER_ADDRESS);
    private static final MapThrottle throttle = new MapThrottle(MapConstants.MAP_DOWNLOAD_KIB_PER_SECOND * 1024, MapConstants.RATE_BURST_BYTES);

    private DownloadController() {}

    /**
     * Starts a download, or says why not and closes the connection.
     * @param connection The download's own connection, which has no session.
     * @param ticket The ticket of the player's offer.
     * @param digest The file's SHA-256.
     * @param offset The first byte the player still needs.
     */

    public static void start(Connection connection, byte[] ticket, byte[] digest, long offset) {
        Session session = MapController.findByTicket(ticket);

        // Strangers learn nothing, not even which maps there are.
        if (session == null) {
            refuse(connection, MapRefusal.TICKET);
            return;
        }

        CustomMap map = MapController.find(session, digest);

        // Its file left the folder, or the client is mixed up.
        if (map == null || offset > map.getSize()) {
            refuse(connection, MapRefusal.NO_SUCH_MAP);
            return;
        }

        SessionMaps maps = session.getClient().getMaps();
        InetAddress address = connection.getAddress();

        // A client that lost its download frees its own slot.
        maps.replace(null);

        // Fetching in a loop would burn the owner's bandwidth.
        if (!maps.getBudget().covers(map.getSize() - (int) offset)) {
            refuse(connection, MapRefusal.TOO_FAST);
            return;
        }

        // The games share this server's line.
        if (!slots.open(address)) {
            refuse(connection, MapRefusal.BUSY);
            return;
        }

        MapDownload download = new MapDownload(connection.getChannel(), map, (int) offset, maps.getBudget(), throttle, () -> slots.close(address));

        Log.info(SessionController.describe(session) + " downloads map " + map.number() + " from byte " + offset + " connection="
                + connection.getChannel().id().asShortText() + ".");

        connection.setDownload(download);
        maps.replace(download);
        download.start();

        // The player may have dropped just now, which ends its downloads.
        if (SessionController.get(session.getId()) != session) maps.replace(null);
    }

    /**
     * Tells a client why it gets no file, then closes its connection.
     * @param connection The connection.
     * @param reason The reason.
     */

    private static void refuse(Connection connection, MapRefusal reason) {
        Log.info("Download " + connection.getChannel().id().asShortText() + " refused: " + reason + ".");
        connection.getChannel().writeAndFlush(new MapsPacket(reason)).addListener(ChannelFutureListener.CLOSE);
    }
}
