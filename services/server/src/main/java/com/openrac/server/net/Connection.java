package com.openrac.server.net;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;

import com.openrac.common.net.limits.RateLimit;
import com.openrac.common.net.netty.handlers.PacketHandler;
import com.openrac.common.system.constants.AccountConstants;
import com.openrac.common.utils.logger.Log;
import com.openrac.common.utils.logger.LogThrottle;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.game.maps.MapDownload;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.ChatConstants;
import com.openrac.server.system.constants.ConnectionConstants;
import com.openrac.server.system.constants.MapConstants;
import com.openrac.server.system.constants.MarkerConstants;
import com.openrac.server.system.constants.PartyConstants;
import com.openrac.server.system.constants.RelayConstants;
import com.openrac.server.system.constants.UiConstants;

import java.net.InetAddress;

/**
 * One player's TCP connection to this server: its channel, its session once it has said hello, and
 * the rate limits its packets draw from. Only the connection's event loop touches it.
 */

public class Connection {
    private final ChannelHandlerContext context;

    private final RateLimit roomLimit = new RateLimit(ChatConstants.ROOM_BURST, ChatConstants.ROOMS_PER_SECOND);
    private final RateLimit pingLimit = new RateLimit(MarkerConstants.MARKER_BURST, MarkerConstants.MARKERS_PER_SECOND);
    private final RateLimit cardLimit = new RateLimit(ChatConstants.CARD_BURST, ChatConstants.CARDS_PER_SECOND);
    private final RateLimit chatLimit = new RateLimit(ChatConstants.CHAT_BURST, ChatConstants.CHAT_PER_SECOND);
    private final RateLimit reportLimit = new RateLimit(ConnectionConstants.REPORT_BURST, ConnectionConstants.REPORTS_PER_SECOND);
    private final RateLimit admissionLimit = new RateLimit(PartyConstants.PARTY_BURST, PartyConstants.PARTY_PER_SECOND);
    private final RateLimit partyLimit = new RateLimit(PartyConstants.PARTY_BURST, PartyConstants.PARTY_PER_SECOND);
    private final RateLimit dataLimit = new RateLimit(RelayConstants.DATA_BURST, RelayConstants.DATA_PER_SECOND);
    private final RateLimit timeLimit = new RateLimit(ConnectionConstants.TIME_BURST, ConnectionConstants.TIME_PER_SECOND);
    private final RateLimit statsLimit = new RateLimit(AccountConstants.ACCOUNT_REQUEST_BURST, AccountConstants.ACCOUNT_REQUEST_PER_SECOND);
    private final RateLimit mapLimit = new RateLimit(MapConstants.REQUEST_BURST, MapConstants.REQUESTS_PER_SECOND);
    private final RateLimit uiLimit = new RateLimit(UiConstants.UI_BURST, UiConstants.UI_PER_SECOND);

    private final RateLimit strikeLimit = new RateLimit(ConnectionConstants.STRIKE_BURST, ConnectionConstants.STRIKES_FORGIVEN_PER_SECOND);
    private final LogThrottle strikeLines = new LogThrottle(ConnectionConstants.DROP_LOG_SECONDS);

    private Session session; // Null until the client says hello.
    private InetAddress address; // Set while the connection counts against its address.
    private MapDownload download; // Null on every connection that sends no map file.

    /**
     * Wraps a connection.
     * @param context The channel handler context of the connection.
     */

    public Connection(ChannelHandlerContext context) {
        this.context = context;
    }

    /**
     * Logs why the player is being dropped and closes the connection.
     * @param reason What the player did wrong.
     */

    public void reject(String reason) {
        PacketHandler.reject(context, reason);
    }

    /**
     * Counts a packet dropped over its rate, closing a connection that keeps flooding.
     * @param packet The kind of packet that was dropped.
     */

    public void strike(String packet) {
        // Strikes are forgiven over time, so only a sustained flood is closed.
        if (!strikeLimit.take()) {
            reject("kept flooding " + packet + " packets");
            return;
        }

        long held = strikeLines.pass();

        // One line per interval, with the drops in between counted.
        if (held < 0) return;

        Log.warning(SessionController.describe(session) + " is over its " + packet + " rate; dropping packets (" + held + " more since the last line).");
    }

    /**
     * @return The channel handler context of the connection.
     */

    public ChannelHandlerContext getContext() {
        return context;
    }

    /**
     * @return The channel of the connection.
     */

    public Channel getChannel() {
        return context.channel();
    }

    /**
     * @return The session, or null before the client has said hello.
     */

    public Session getSession() {
        return session;
    }

    /**
     * @return The address the connection counts against, or null when it does not.
     */

    public InetAddress getAddress() {
        return address;
    }

    /**
     * @return The bucket for rooms, blocks and clock samples, enough for a host serving 23 peers.
     */

    public RateLimit getRoomLimit() {
        return roomLimit;
    }

    /**
     * @return The bucket for map markers, malformed ones and repeated cancels included.
     */

    public RateLimit getPingLimit() {
        return pingLimit;
    }

    /**
     * @return The bucket for player cards, one every two seconds.
     */

    public RateLimit getCardLimit() {
        return cardLimit;
    }

    /**
     * @return The bucket for chat messages.
     */

    public RateLimit getChatLimit() {
        return chatLimit;
    }

    /**
     * @return The bucket evidence samples and reports share.
     */

    public RateLimit getReportLimit() {
        return reportLimit;
    }

    /**
     * @return The bucket for a newer client's control round trips, as its login already takes two
     * credits of the party bucket.
     */

    public RateLimit getAdmissionLimit() {
        return admissionLimit;
    }

    /**
     * @return The bucket for party requests and token proofs.
     */

    public RateLimit getPartyLimit() {
        return partyLimit;
    }

    /**
     * @return The bucket for game data.
     */

    public RateLimit getDataLimit() {
        return dataLimit;
    }

    /**
     * @return The bucket for clock requests.
     */

    public RateLimit getTimeLimit() {
        return timeLimit;
    }

    /**
     * @return The bucket for profile and ranking reads, the same burst a hub answers.
     */

    public RateLimit getStatsLimit() {
        return statsLimit;
    }

    /**
     * @return The bucket for lobby screen requests.
     */

    public RateLimit getUiLimit() {
        return uiLimit;
    }

    /**
     * @return The bucket for a room's map and the progress with it.
     */

    public RateLimit getMapLimit() {
        return mapLimit;
    }

    /**
     * @return The map file going out on this connection, or null.
     */

    public MapDownload getDownload() {
        return download;
    }

    /**
     * @param session The session this connection now speaks for.
     */

    public void setSession(Session session) {
        this.session = session;
    }

    /**
     * @param address The address the connection counts against.
     */

    public void setAddress(InetAddress address) {
        this.address = address;
    }

    /**
     * @param download The map file going out on this connection.
     */

    public void setDownload(MapDownload download) {
        this.download = download;
    }
}
