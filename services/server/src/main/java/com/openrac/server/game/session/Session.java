package com.openrac.server.game.session;

import io.netty.channel.Channel;

import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.OutputBuffer;
import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.common.net.packets.model.servers.ServerMember;
import com.openrac.common.net.tls.ServerTls;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.Utils;
import com.openrac.server.controllers.TelemetryController;
import com.openrac.server.game.chat.PlayerCard;
import com.openrac.server.game.chat.Social;
import com.openrac.server.game.moderation.evidence.SessionEvidence;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.relay.RelayStats;
import com.openrac.server.game.relay.SessionRelay;
import com.openrac.server.game.session.SessionMetrics.Counter;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * A player's connection after its greeting: the session id the server assigned, the connection it
 * is on and the party it is in, if any. Everything else about the player sits in an object of its
 * own: who it is, what its client can do, whether it is here, what it may do and how datagrams
 * reach it. A session outlives its connection when its client comes back with RESUME.
 * The party and the connection change under the party controller's lock. Every thread may read
 * them, so they are volatile, and each component names the lock or thread that guards it.
 */

public class Session {
    // Starts at 1 because 0 is the broadcast target.
    private static final AtomicInteger nextId = new AtomicInteger(1);

    private final int id;

    private final PlayerIdentity identity;
    private final ClientProfile client;
    private final Presence presence = new Presence();
    private final SessionAccess access = new SessionAccess(this);
    private final DatagramPath datagrams = new DatagramPath();
    private final Latency latency = new Latency();
    private final SessionUi ui = new SessionUi();
    private final Social social = new Social();

    private final SessionRelay relay;
    private final SessionEvidence evidence = new SessionEvidence();
    private final SessionMetrics metrics = new SessionMetrics();

    private volatile Channel channel; // Replaced when the player resumes.
    private volatile Party party; // Read from other members' threads.
    private volatile PlayerCard card;

    /**
     * Creates a session with the next free id.
     * @param channel The connection's channel.
     * @param name The player's display name.
     * @param resumes Whether the client said it comes back with RESUME.
     * @param readsSlots Whether the client said it reads SLOTS.
     * @param keepsAlive Whether the client said it sends TIME every few seconds.
     */

    public Session(Channel channel, String name, boolean resumes, boolean readsSlots, boolean keepsAlive) {
        this.id = nextId.getAndIncrement();
        this.channel = channel;
        this.identity = new PlayerIdentity(name);
        this.client = new ClientProfile(resumes, readsSlots, keepsAlive);
        this.relay = new SessionRelay(this, channel);

        Integer handshake = channel.attr(ServerTls.handshakeMillis).get();

        // The TLS handshake is the first round trip measured.
        if (handshake != null) metrics.setRtt(handshake);
    }

    /**
     * Binds the server-selected name and verified identity.
     * @param name Public label.
     * @param playerKey Stable account key or empty for guests.
     * @param installId Scoped installation id.
     * @param accountId Existing stats account or zero.
     */

    public void identify(String name, String playerKey, String installId, long accountId) {
        identity.bind(channel, name, playerKey, installId, accountId);

        // The identity may turn out to be banned.
        if (!access.refresh()) close();
    }

    /**
     * Writes and flushes a packet to this session's connection.
     * @param packet The packet to send.
     */

    public void send(OutgoingPacket packet) {
        // Nothing reaches a connection that has gone.
        if (isAway()) return;

        channel.writeAndFlush(packet);
    }

    /**
     * Moves the session to a new connection, which starts out on TCP.
     * @param channel The connection that proved it holds this session.
     * @param received How many RELAY packets the client got, or -1 for one that does not count.
     * @return The connection it had.
     */

    public Channel rebind(Channel channel, int received) {
        Channel old = this.channel;

        datagrams.reset();
        this.channel = channel;
        presence.comeBack();

        // Last, as it takes along what came until now.
        relay.rebind(channel, received);

        return old;
    }

    /**
     * Closes the connection of a client that went quiet.
     */

    public void close() {
        channel.close();
    }

    /**
     * @return A point-in-time projection without resume or datagram credentials.
     */

    public ServerMember snapshot() {
        Party room = party;
        RelayStats stats = relay.getStats();

        // A session outside a party names no room.
        return new ServerMember(id, getAccountId(), getName(), Utils.getAddress(channel.remoteAddress()), getPlayerKey(), metrics.getVersion(), client.getBuild(),
                client.getRegion(), metrics.getMods(), room == null ? "" : room.getCode(), metrics.getSince(), metrics.getRoomSince(), metrics.getRtt(), metrics.getJitter(),
                datagrams.isActive(System.nanoTime()), metrics.getCount(Counter.DATAGRAMS), metrics.getCount(Counter.FALLBACKS), stats.getTotalIn(), stats.getTotalOut(), stats.getLosses(),
                metrics.getIntegrity(), metrics.getCount(Counter.VOICE), metrics.getCount(Counter.CHAT), metrics.getCount(Counter.PINGS), isAway());
    }

    /**
     * @param channel A connection.
     * @return Whether the session is on that connection.
     */

    public boolean isOn(Channel channel) {
        return this.channel == channel;
    }

    /**
     * @return Whether the connection dropped and the slot waits.
     */

    public boolean isAway() {
        return presence.isAway();
    }

    /**
     * @return Whether the client speaks versioned admission.
     */

    public boolean hasFilters() {
        return client.hasExtension(CapabilityConstants.EXT_FILTERS);
    }

    /**
     * @return Whether the secure link negotiated in-game moderation.
     */

    public boolean hasAdminProtocol() {
        return client.hasExtension(CapabilityConstants.EXT_ADMIN);
    }

    /**
     * @return Whether this client negotiated chat and completed login.
     */

    public boolean canChat() {
        return client.canChat(!getInstallId().isEmpty());
    }

    /**
     * @return The session id.
     */

    public int getId() {
        return id;
    }

    /**
     * @return The connection this session is on.
     */

    public Channel getChannel() {
        return channel;
    }

    /**
     * @return The party this session is in, or null.
     */

    public Party getParty() {
        return party;
    }

    /**
     * @return Full card for local policy, including hidden fields.
     */

    public PlayerCard getCard() {
        return card;
    }

    /**
     * @return How many game slots the client's console fills.
     */

    public int getPlayers() {
        return client.getPlayers();
    }

    /**
     * @return The player's display name.
     */

    public String getName() {
        return identity.getName();
    }

    /**
     * @return Stable identity for account bans and sessions, empty for guests.
     */

    public String getPlayerKey() {
        return identity.getPlayerKey();
    }

    /**
     * @return The public block identifier. Only a verified player key can grant rights.
     */

    public String getContactKey() {
        return identity.getContactKey();
    }

    /**
     * @return Per-server device ban identifier.
     */

    public String getInstallId() {
        return identity.getInstallId();
    }

    /**
     * @return The hub's account the player proved it holds, 0 for none.
     */

    public long getAccountId() {
        return identity.getAccountId();
    }

    /**
     * @return The key, account, device or session that a party's own rules know this player by.
     */

    public String getSubject() {
        return identity.getSubject(id);
    }

    /**
     * @return What the player's client is and can do.
     */

    public ClientProfile getClient() {
        return client;
    }

    /**
     * @return Whether the player is here, loading or gone.
     */

    public Presence getPresence() {
        return presence;
    }

    /**
     * @return What the operator, the hub and the party let this player do.
     */

    public SessionAccess getAccess() {
        return access;
    }

    /**
     * @return How datagrams reach this session.
     */

    public DatagramPath getDatagrams() {
        return datagrams;
    }

    /**
     * @return The measured round trip.
     */

    public Latency getLatency() {
        return latency;
    }

    /**
     * @return The menus the player has open.
     */

    public SessionUi getUi() {
        return ui;
    }

    /**
     * @return The player's blocks, invitations and lobby room.
     */

    public Social getSocial() {
        return social;
    }

    /**
     * @return What this session sends to its party and receives from it.
     */

    public SessionRelay getRelay() {
        return relay;
    }

    /**
     * @return The receipts this player may report others with.
     */

    public SessionEvidence getEvidence() {
        return evidence;
    }

    /**
     * @return The counters the hub is told about this session.
     */

    public SessionMetrics getMetrics() {
        return metrics;
    }

    /**
     * Sets the party this session is in.
     * @param party The party, or null when it leaves one.
     */

    public void setParty(Party party) {
        // Retain the departing room until its leave has been recorded.
        if (this.party != null) TelemetryController.logEvent(EventKind.LEAVE, this, this.party, "LEFT", 0);

        boolean previousMute = this.party != null && this.party.getSanctions().isMuted(this, true);

        this.party = party;

        // A party's own mute ends with the party.
        if (previousMute || party != null && party.getSanctions().isMuted(this, true)) access.publishVoiceMute();

        metrics.changeRoom();

        // Leaving a party joins no other.
        if (party != null) TelemetryController.logEvent(EventKind.JOIN, this, party, "JOINED", 0);
    }

    /**
     * @param card Last validated declaration.
     */

    public void setCard(PlayerCard card) {
        this.card = card;
    }

    /**
     * Writes the session as party members see it.
     * @return The session id followed by the display name.
     */

    public OutputBuffer serialize() {
        OutputBuffer buffer = new OutputBuffer();

        buffer.writeInt(id);
        buffer.writeString(getName());

        return buffer;
    }
}
